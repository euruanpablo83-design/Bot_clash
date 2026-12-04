package com.clashfarm

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.graphics.Bitmap
import android.os.Build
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
    private var lastScanAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Serviço conectado")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!monitoring || event == null || event.packageName?.toString() != GAME_PACKAGE) return
        gameIsOpen = true
        val now = System.currentTimeMillis()
        if (now - lastScanAt < SCAN_INTERVAL_MS || !scanInProgress.compareAndSet(false, true)) return
        lastScanAt = now
        captureAndReadScreen()
    }

    private fun captureAndReadScreen() {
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
                        scanInProgress.set(false)
                        publish("Não foi possível converter a captura.")
                        return
                    }

                    recognizer.process(InputImage.fromBitmap(captured, 0))
                        .addOnSuccessListener { visionText ->
                            val loot = readLootFromTopLeft(visionText, captured.width, captured.height)
                            if (loot == null) {
                                publish("Jogo aberto; não localizei os 2 valores de saque no canto superior esquerdo. Deixe a tela de adversário aberta.")
                            } else {
                                val goldOk = loot.gold >= minimumGold
                                val elixirOk = loot.elixir >= minimumElixir
                                val decision = if (goldOk && elixirOk) "VILA APROVADA" else "PULAR VILA"
                                publish("$decision • Ouro: ${loot.gold} • Elixir: ${loot.elixir} • Exigido: ${minimumGold}/${minimumElixir}")
                                Log.i(TAG, "Saque lido: ouro=${loot.gold}, elixir=${loot.elixir}, texto=${visionText.text}")
                            }
                        }
                        .addOnFailureListener { error ->
                            publish("Falha no OCR: ${error.localizedMessage}")
                            Log.e(TAG, "Erro no OCR", error)
                        }
                        .addOnCompleteListener {
                            captured.recycle()
                            scanInProgress.set(false)
                        }
                } catch (error: Exception) {
                    bitmap?.recycle()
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

    /**
     * Na tela de adversário, "Saque disponível" e os três valores ficam
     * no canto superior esquerdo. Usa somente linhas nessa região e
     * interpreta a ordem visual: ouro, elixir e elixir negro.
     */
    private fun readLootFromTopLeft(text: Text, width: Int, height: Int): Loot? {
        val candidates = text.textBlocks
            .flatMap { it.lines }
            .mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val centerX = box.centerX().toFloat() / width
                val centerY = box.centerY().toFloat() / height
                if (centerX > 0.27f || centerY < 0.09f || centerY > 0.34f) return@mapNotNull null
                val digits = line.text.filter { it.isDigit() }
                val value = digits.toLongOrNull() ?: return@mapNotNull null
                if (value < 1000L) return@mapNotNull null
                Pair(box.centerY(), value)
            }
            .sortedBy { it.first }
            .map { it.second }

        if (candidates.size < 2) return null
        return Loot(candidates[0], candidates[1])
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
        if (::recognizer.isInitialized) recognizer.close()
        super.onDestroy()
    }

    private data class Loot(val gold: Long, val elixir: Long)

    companion object {
        const val GAME_PACKAGE = "com.supercell.clashofclans"
        private const val TAG = "ClashFarm"
        private const val SCAN_INTERVAL_MS = 2500L

        @Volatile var monitoring = false
        @Volatile var gameIsOpen = false
        @Volatile var minimumGold = 500000L
        @Volatile var minimumElixir = 500000L
        @Volatile var latestStatus = "Aguardando o Clash of Clans."
    }
}