package com.clashfarm

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class GameAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val scanInProgress = AtomicBoolean(false)
    private var lastScanAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Serviço conectado")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!monitoring || event == null) return
        val packageName = event.packageName?.toString()
        if (packageName != GAME_PACKAGE) return

        gameIsOpen = true
        val now = System.currentTimeMillis()
        if (now - lastScanAt < SCAN_INTERVAL_MS || !scanInProgress.compareAndSet(false, true)) return
        lastScanAt = now
        captureAndReadScreen()
    }

    private fun captureAndReadScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            scanInProgress.set(false)
            publish("Android 11 ou superior é necessário para ler a tela nesta versão.")
            return
        }

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                try {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                    val bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                    wrapped?.recycle()
                    hardwareBuffer.close()
                    if (bitmap == null) {
                        scanInProgress.set(false)
                        publish("Não foi possível converter a captura da tela.")
                        return
                    }

                    recognizer.process(InputImage.fromBitmap(bitmap, 0))
                        .addOnSuccessListener { visionText ->
                            val text = visionText.text
                            val numbers = Regex("\\d[\\d.,]*")
                                .findAll(text)
                                .mapNotNull { match -> match.value.filter { it.isDigit() }.toLongOrNull() }
                                .filter { it > 0 }
                                .toList()
                            val labelFound = text.contains("ouro", true) ||
                                text.contains("elixir", true) ||
                                text.contains("gold", true)
                            val summary = if (numbers.isEmpty()) {
                                "Jogo aberto; OCR não encontrou números legíveis."
                            } else {
                                "Jogo aberto; números lidos: ${numbers.joinToString()}. " +
                                    if (labelFound) "Rótulos de recursos detectados." else
                                        "Ainda não foi possível confirmar quais números são ouro/elixir."
                            }
                            publish(summary)
                            Log.i(TAG, "OCR: $text")
                        }
                        .addOnFailureListener { error ->
                            publish("Falha no OCR: ${error.localizedMessage}")
                            Log.e(TAG, "Erro no reconhecimento de texto", error)
                        }
                        .addOnCompleteListener {
                            bitmap.recycle()
                            scanInProgress.set(false)
                        }
                } catch (error: Exception) {
                    scanInProgress.set(false)
                    publish("Erro ao processar captura: ${error.localizedMessage}")
                    Log.e(TAG, "Falha na captura", error)
                }
            }

            override fun onFailure(errorCode: Int) {
                scanInProgress.set(false)
                publish("Captura de tela indisponível (código $errorCode).")
                Log.w(TAG, "Screenshot falhou: $errorCode")
            }
        })
    }

    private fun publish(message: String) {
        latestStatus = message
        Log.i(TAG, message)
    }

    override fun onInterrupt() {
        monitoring = false
        Log.i(TAG, "Acessibilidade interrompida")
    }

    override fun onDestroy() {
        recognizer.close()
        super.onDestroy()
    }

    companion object {
        const val GAME_PACKAGE = "com.supercell.clashofclans"
        private const val TAG = "ClashFarm"
        private const val SCAN_INTERVAL_MS = 2500L

        @Volatile var monitoring: Boolean = false
        @Volatile var gameIsOpen: Boolean = false
        @Volatile var minimumGold: Long = 500000L
        @Volatile var minimumElixir: Long = 500000L
        @Volatile var latestStatus: String = "Aguardando o Clash of Clans."
    }
}
