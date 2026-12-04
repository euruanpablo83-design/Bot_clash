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
import java.util.concurrent.atomic.AtomicBoolean

class GameAccessibilityService : AccessibilityService() {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val scanInProgress = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var screenWidth = 0
    private var screenHeight = 0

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
                        return
                    }
                    screenWidth = source.width
                    screenHeight = source.height

                    if (source.width <= source.height) {
                        finishScan("A captura veio em formato retrato. Deixe o Clash of Clans aberto na tela de busca em paisagem.")
                        scheduleNextScan()
                        return
                    }

                    // O quadro de saque fica no canto superior esquerdo da tela de batalha.
                    val left = (source.width * ROI_LEFT).toInt().coerceIn(0, source.width - 1)
                    val top = (source.height * ROI_TOP).toInt().coerceIn(0, source.height - 1)
                    val right = (source.width * ROI_RIGHT).toInt().coerceIn(left + 1, source.width)
                    val bottom = (source.height * ROI_BOTTOM).toInt().coerceIn(top + 1, source.height)
                    cropBitmap = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
                    val crop = cropBitmap ?: run {
                        finishScan("Não consegui recortar a área de saque.")
                        return
                    }

                    recognizer.process(InputImage.fromBitmap(crop, 0))
                        .addOnSuccessListener { visionText ->
                            val loot = parseLootRegion(visionText, crop.width, crop.height)
                            if (loot == null) {
                                publish("Não consegui confirmar ouro e elixir na área de saque. Não vou pular esta vila; tentando ler novamente.")
                                scheduleNextScan()
                            } else {
                                val goldOk = loot.gold >= minimumGold
                                val elixirOk = loot.elixir >= minimumElixir
                                if (goldOk && elixirOk) {
                                    monitoring = false
                                    handler.removeCallbacks(repeatScan)
                                    publish("VILA ENCONTRADA! Ouro: ${loot.gold} • Elixir: ${loot.elixir}. Busca parada.")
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

        // Precisamos de dois valores independentes, em linhas diferentes, na ordem ouro/elixir.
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
        val path = Path().apply {
            moveTo(screenWidth * NEXT_BUTTON_X, screenHeight * NEXT_BUTTON_Y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()

        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                publish("Próxima vila solicitada. Aguardando carregar…")
                handler.postDelayed(repeatScan, NEXT_LOAD_DELAY_MS)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                publish("Toque em Próxima cancelado pelo Android. Verifique a tela e a Acessibilidade.")
                scheduleNextScan()
            }
        }, null)
        if (!accepted) {
            publish("Android não aceitou o toque. Nenhuma vila foi pulada.")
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
        private const val RETRY_DELAY_MS = 2200L
        private const val NEXT_LOAD_DELAY_MS = 3500L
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
        @Volatile var gameIsOpen = false
        @Volatile var minimumGold = 500000L
        @Volatile var minimumElixir = 500000L
        @Volatile var latestStatus = "Aguardando o Clash of Clans."
    }
}