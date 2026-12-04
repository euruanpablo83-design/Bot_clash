package com.clashfarm

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicBoolean

class GameAccessibilityService : AccessibilityService() {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val scanInProgress = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var screenWidth = 0
    private var screenHeight = 0
    // 0 = aguardando vila inicial; 1 = aguardando menu Multijogador;
    // 2 = aguardando botão Encontrar partida; 3 = aguardando carregar a busca.
    private var resumeStep = 0

    private val repeatScan = object : Runnable {
        override fun run() {
            if (monitoring && gameIsOpen && !scanInProgress.get()) captureAndReadScreen()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        publish("Acessibilidade conectada. Abra o Clash of Clans.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() != GAME_PACKAGE) return
        gameIsOpen = true
        if (!monitoring || !scanInProgress.compareAndSet(false, true)) return
        captureAndReadScreen(alreadyLocked = true)
    }

    private fun captureAndReadScreen(alreadyLocked: Boolean = false) {
        if (!monitoring) {
            scanInProgress.set(false)
            return
        }
        if (!alreadyLocked && !scanInProgress.compareAndSet(false, true)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            finishScan("Android 11 ou superior é necessário.")
            return
        }

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                var fullBitmap: Bitmap? = null
                var cropBitmap: Bitmap? = null
                try {
                    val buffer = screenshot.hardwareBuffer
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    fullBitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    hardwareBitmap?.recycle()
                    buffer.close()

                    val source = fullBitmap
                    if (source == null) {
                        finishScan("Captura recebida, mas não foi possível convertê-la em imagem.")
                        scheduleNextScan()
                        return
                    }
                    screenWidth = source.width
                    screenHeight = source.height

                    if (source.width <= source.height) {
                        finishScan("Deixe o Clash of Clans aberto em paisagem.")
                        scheduleNextScan()
                        source.recycle()
                        return
                    }

                    if (waitingForReturn) {
                        recognizer.process(InputImage.fromBitmap(source, 0))
                            .addOnSuccessListener { visionText ->
                                handleReturnScreen(visionText)
                                Log.i(TAG, "OCR retorno: ${visionText.text}")
                            }
                            .addOnFailureListener { error ->
                                publish("Aguardando a vila inicial. Não reconheci a tela; não vou tocar em nada.")
                                Log.e(TAG, "OCR retorno falhou", error)
                            }
                            .addOnCompleteListener {
                                source.recycle()
                                scanInProgress.set(false)
                                scheduleNextScan()
                            }
                        return
                    }

                    // Área do painel "Saque disponível", no canto superior esquerdo.
                    val left = (source.width * ROI_LEFT).toInt().coerceIn(0, source.width - 1)
                    val top = (source.height * ROI_TOP).toInt().coerceIn(0, source.height - 1)
                    val right = (source.width * ROI_RIGHT).toInt().coerceIn(left + 1, source.width)
                    val bottom = (source.height * ROI_BOTTOM).toInt().coerceIn(top + 1, source.height)
                    cropBitmap = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
                    val crop = cropBitmap ?: run {
                        finishScan("Não consegui recortar a área de saque.")
                        source.recycle()
                        scheduleNextScan()
                        return
                    }

                    recognizer.process(InputImage.fromBitmap(crop, 0))
                        .addOnSuccessListener { visionText ->
                            val loot = parseLootRegion(visionText, crop.width, crop.height)
                            if (loot == null) {
                                publish("Não consegui confirmar ouro e elixir. Não vou pular esta vila; tentando ler novamente.")
                                scheduleNextScan()
                            } else {
                                val goldOk = loot.gold >= minimumGold
                                val elixirOk = loot.elixir >= minimumElixir
                                if (goldOk && elixirOk) {
                                    waitingForReturn = true
                                    resumeStep = 0
                                    publish("VILA ENCONTRADA! Ouro: ${loot.gold} • Elixir: ${loot.elixir}. Ataque manual; depois volte à vila inicial que retomarei a busca.")
                                    scheduleNextScan()
                                } else {
                                    publish("Vila abaixo dos mínimos • Ouro: ${loot.gold} • Elixir: ${loot.elixir}. Próxima vila…")
                                    tapNextVillage()
                                }
                            }
                            Log.i(TAG, "OCR região saque: ${visionText.text}")
                        }
                        .addOnFailureListener { error ->
                            publish("Erro no reconhecimento: ${error.localizedMessage}. Não vou pular esta vila.")
                            scheduleNextScan()
                            Log.e(TAG, "OCR falhou", error)
                        }
                        .addOnCompleteListener {
                            crop.recycle()
                            source.recycle()
                            scanInProgress.set(false)
                        }
                } catch (error: Exception) {
                    cropBitmap?.recycle()
                    fullBitmap?.recycle()
                    finishScan("Erro ao analisar a captura: ${error.localizedMessage}")
                    scheduleNextScan()
                    Log.e(TAG, "Falha na captura/OCR", error)
                }
            }

            override fun onFailure(errorCode: Int) {
                finishScan("Não foi possível capturar a tela (código $errorCode).")
                scheduleNextScan()
            }
        })
    }

    private fun handleReturnScreen(text: Text) {
        if (!monitoring || !waitingForReturn) return
        val lines = text.textBlocks.flatMap { it.lines }
        fun normalized(value: String): String =
            Normalizer.normalize(value.uppercase(), Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .replace(Regex("[^A-Z0-9 ]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        val candidates = lines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            Triple(normalized(line.text), box.centerX().toFloat(), box.centerY().toFloat())
        }

        when (resumeStep) {
            0 -> {
                val attack = candidates.firstOrNull { it.first == "ATACAR" }
                val homeMarker = candidates.any {
                    it.first == "LOJA" || it.first == "CLA" || it.first.contains("MELHORIAS") ||
                        it.first.contains("CONSTRUTORES")
                }
                if (attack != null && homeMarker) {
                    publish("Vila inicial reconhecida. Abrindo o menu de ataque…")
                    tapAt(attack.second, attack.third) {
                        resumeStep = 1
                        scheduleNextScan()
                    }
                } else {
                    publish("Ataque concluído? Volte à tela da vila inicial. A busca está pausada.")
                }
            }
            1 -> {
                val multiplayer = candidates.firstOrNull {
                    it.first.contains("MULTIJOGADOR") || it.first.contains("MULTIPLAYER")
                }
                if (multiplayer != null) {
                    publish("Menu de ataque reconhecido. Abrindo Multijogador…")
                    tapAt(multiplayer.second, multiplayer.third) {
                        resumeStep = 2
                        scheduleNextScan()
                    }
                } else {
                    publish("Aguardando o menu de ataque do Clash of Clans…")
                }
            }
            2 -> {
                val findMatch = candidates.firstOrNull {
                    (it.first.contains("ENCONTRAR") || it.first.contains("PROCURAR") || it.first.contains("BUSCAR")) &&
                        it.first.contains("PARTIDA")
                }
                if (findMatch != null) {
                    publish("Busca reconhecida. Aguardando a próxima tela…")
                    tapAt(findMatch.second, findMatch.third) {
                        resumeStep = 3
                        scheduleNextScan()
                    }
                } else {
                    publish("Aguardando o botão Encontrar/Buscar partida…")
                }
            }
            3 -> {
                // Em algumas telas do fluxo multiplayer há uma confirmação adicional "Atacar".
                val attack = candidates.firstOrNull { it.first == "ATACAR" }
                if (attack != null) {
                    publish("Confirmação Atacar reconhecida. Abrindo a busca…")
                    tapAt(attack.second, attack.third) {
                        resumeStep = 4
                        handler.postDelayed({
                            if (monitoring && waitingForReturn) {
                                waitingForReturn = false
                                resumeStep = 0
                                publish("Busca retomada automaticamente.")
                                scheduleNextScan()
                            }
                        }, SEARCH_LOAD_DELAY_MS)
                    }
                } else {
                    publish("Aguardando a confirmação Atacar na tela do Multijogador…")
                }
            }
            else -> publish("Preparando a retomada da busca…")
        }
    }

    private fun parseLootRegion(text: Text, width: Int, height: Int): Loot? {
        val lines = text.textBlocks.flatMap { it.lines }
        val normalized = lines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val centerY = box.centerY().toFloat() / height
            val digits = line.text.filter { it.isDigit() }
            val value = digits.toLongOrNull() ?: return@mapNotNull null
            if (centerY !in 0.12f..0.90f || value !in MIN_LOOT..MAX_LOOT) return@mapNotNull null
            Pair(centerY, value)
        }.sortedBy { it.first }

        if (normalized.size < 2) return null
        val first = normalized[0]
        val second = normalized[1]
        if (second.first - first.first < MIN_LINE_GAP) return null
        return Loot(first.second, second.second)
    }

    private fun tapNextVillage() {
        if (!monitoring || screenWidth <= 0 || screenHeight <= 0) {
            scheduleNextScan()
            return
        }
        tapAt(screenWidth * NEXT_BUTTON_X, screenHeight * NEXT_BUTTON_Y) {
            publish("Próxima vila solicitada. Aguardando carregar…")
            handler.postDelayed(repeatScan, NEXT_LOAD_DELAY_MS)
        }
    }

    private fun tapAt(x: Float, y: Float, onCompleted: () -> Unit) {
        if (!monitoring) return
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onCompleted()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                publish("Toque cancelado pelo Android. Mantive a busca pausada para evitar ação incorreta.")
                scheduleNextScan()
            }
        }, null)
        if (!accepted) {
            publish("Android não aceitou o toque. Mantive a busca pausada.")
            scheduleNextScan()
        }
    }

    private fun scheduleNextScan() {
        if (!monitoring) return
        handler.removeCallbacks(repeatScan)
        handler.postDelayed(repeatScan, RETRY_DELAY_MS)
    }

    private fun finishScan(message: String) {
        publish(message)
        scanInProgress.set(false)
    }

    private fun publish(message: String) {
        latestStatus = message
        Log.i(TAG, message)
    }

    override fun onInterrupt() {
        monitoring = false
        waitingForReturn = false
        handler.removeCallbacksAndMessages(null)
        scanInProgress.set(false)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
        super.onDestroy()
    }

    private data class Loot(val gold: Long, val elixir: Long)

    companion object {
        const val GAME_PACKAGE = "com.supercell.clashofclans"
        private const val TAG = "ClashFarm"
        private const val RETRY_DELAY_MS = 2500L
        private const val NEXT_LOAD_DELAY_MS = 3500L
        private const val SEARCH_LOAD_DELAY_MS = 6500L
        private const val MIN_LOOT = 10000L
        private const val MAX_LOOT = 10000000L
        private const val MIN_LINE_GAP = 0.08f
        private const val ROI_LEFT = 0.025f
        private const val ROI_TOP = 0.075f
        private const val ROI_RIGHT = 0.255f
        private const val ROI_BOTTOM = 0.34f
        private const val NEXT_BUTTON_X = 0.89f
        private const val NEXT_BUTTON_Y = 0.72f

        @Volatile var monitoring = false
        @Volatile var waitingForReturn = false
        @Volatile var gameIsOpen = false
        @Volatile var minimumGold = 500000L
        @Volatile var minimumElixir = 500000L
        @Volatile var latestStatus = "Aguardando o Clash of Clans."
    }
}
