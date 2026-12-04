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
    private var lastScanAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0

    private val repeatScan = object : Runnable {
        override fun run() {
            if (monitoring && gameIsOpen && !scanInProgress.get()) captureAndReadScreen()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Serviço conectado")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() != GAME_PACKAGE) return
        gameIsOpen = true
        if (!monitoring) return
        val now = System.currentTimeMillis()
        if (now - lastScanAt < SCAN_INTERVAL_MS || !scanInProgress.compareAndSet(false, true)) return
        lastScanAt = now
        captureAndReadScreen(alreadyLocked = true)
    }

    private fun captureAndReadScreen(alreadyLocked: Boolean = false) {
        if (!monitoring) {
            scanInProgress.set(false)
            return
        }
        if (!alreadyLocked && !scanInProgress.compareAndSet(false, true)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            scanInProgress.set(false)
            publish("Android 11 ou superior é necessário.")
            return
        }

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                var bitmap: Bitmap? = null
                try {
                    val buffer = screenshot.hardwareBuffer
                    val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                    wrapped?.recycle()
                    buffer.close()
                    val captured = bitmap
                    if (captured == null) {
                        finishScan("Não foi possível converter a captura.")
                        return
                    }
                    screenWidth = captured.width
                    screenHeight = captured.height

                    recognizer.process(InputImage.fromBitmap(captured, 0))
                        .addOnSuccessListener { visionText ->
                            val loot = readLootFromTopLeft(visionText, captured.width, captured.height)
                            if (loot == null) {
                                publish("Buscando vila: não consegui validar os valores de saque. Tentarei novamente sem tocar em Próxima.")
                                scheduleNextScan()
                            } else {
                                val goldOk = loot.gold >= minimumGold
                                val elixirOk = loot.elixir >= minimumElixir
                                if (goldOk && elixirOk) {
                                    monitoring = false
                                    handler.removeCallbacks(repeatScan)
                                    publish("VILA ENCONTRADA! Ouro: ${loot.gold} • Elixir: ${loot.elixir}. Busca parada.")
                                } else {
                                    publish("Vila abaixo dos mínimos • Ouro: ${loot.gold} • Elixir: ${loot.elixir}. Tocando em Próxima…")
                                    tapNextVillage()
                                }
                            }
                        }
                        .addOnFailureListener { error ->
                            publish("Falha no OCR: ${error.localizedMessage}. Tentarei novamente.")
                            scheduleNextScan()
                            Log.e(TAG, "Erro no OCR", error)
                        }
                        .addOnCompleteListener {
                            captured.recycle()
                            scanInProgress.set(false)
                        }
                } catch (error: Exception) {
                    bitmap?.recycle()
                    finishScan("Erro ao processar captura: ${error.localizedMessage}")
                    scheduleNextScan()
                    Log.e(TAG, "Falha na captura", error)
                }
            }

            override fun onFailure(errorCode: Int) {
                finishScan("Captura de tela indisponível (código $errorCode).")
                scheduleNextScan()
            }
        })
    }

    private fun readLootFromTopLeft(text: Text, width: Int, height: Int): Loot? {
        val hasLootLabel = text.textBlocks.any { block ->
            block.lines.any { it.text.lowercase().contains("saque") || it.text.lowercase().contains("dispon") }
        }
        if (!hasLootLabel) return null

        val values = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val x = box.centerX().toFloat() / width
            val y = box.centerY().toFloat() / height
            if (x > 0.24f || y !in 0.12f..0.31f) return@mapNotNull null
            val digits = line.text.filter { it.isDigit() }
            val value = digits.toLongOrNull() ?: return@mapNotNull null
            if (value !in 10000L..10000000L) return@mapNotNull null
            Pair(box.centerY(), value)
        }.sortedBy { it.first }.map { it.second }

        if (values.size < 2) return null
        return Loot(values[0], values[1])
    }

    private fun tapNextVillage() {
        if (!monitoring || screenWidth <= 0 || screenHeight <= 0) {
            scheduleNextScan()
            return
        }
        val x = screenWidth * NEXT_BUTTON_X
        val y = screenHeight * NEXT_BUTTON_Y
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                publish("Próxima vila solicitada. Aguardando carregar a nova vila…")
                handler.postDelayed(repeatScan, NEXT_LOAD_DELAY_MS)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                publish("Não consegui tocar em Próxima. Verifique a permissão de gestos e a tela do jogo.")
                scheduleNextScan()
            }
        }, null)
        if (!accepted) {
            publish("O Android recusou o toque em Próxima. Verifique a Acessibilidade.")
            scheduleNextScan()
        }
    }

    private fun scheduleNextScan() {
        if (monitoring) handler.removeCallbacks(repeatScan).also {
            handler.postDelayed(repeatScan, RETRY_DELAY_MS)
        }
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
        handler.removeCallbacks(repeatScan)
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
        private const val SCAN_INTERVAL_MS = 2500L
        private const val RETRY_DELAY_MS = 2500L
        private const val NEXT_LOAD_DELAY_MS = 3500L
        // Relative to the landscape game screenshot: center of the orange "Próxima" button.
        private const val NEXT_BUTTON_X = 0.89f
        private const val NEXT_BUTTON_Y = 0.72f

        @Volatile var monitoring = false
        @Volatile var gameIsOpen = false
        @Volatile var minimumGold = 500000L
        @Volatile var minimumElixir = 500000L
        @Volatile var latestStatus = "Aguardando o Clash of Clans."
    }
}