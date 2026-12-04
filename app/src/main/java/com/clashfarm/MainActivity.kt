package com.clashfarm

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusUpdater = object : Runnable {
        override fun run() {
            statusView?.text = "Status: ${GameAccessibilityService.latestStatus}"
            uiHandler.postDelayed(this, 1000)
        }
    }
    private var statusView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = TextView(this).apply {
            text = "ClashFarm 0.2.0"
            textSize = 28f
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Galaxy S24 • Centro de Vila 14 • Português"
            textSize = 15f
            gravity = Gravity.CENTER
        }
        val status = TextView(this).apply {
            text = "Status: aguardando configuração"
            textSize = 15f
            gravity = Gravity.CENTER
        }
        statusView = status
        val goldInput = EditText(this).apply {
            hint = "Ouro mínimo (ex.: 500000)"
            inputType = 2
            setText("500000")
        }
        val elixirInput = EditText(this).apply {
            hint = "Elixir mínimo (ex.: 500000)"
            inputType = 2
            setText("500000")
        }
        val accessibility = Button(this).apply {
            text = "Abrir configurações de Acessibilidade"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val start = Button(this).apply {
            text = "Iniciar busca de vilas"
            setOnClickListener {
                GameAccessibilityService.minimumGold = goldInput.text.toString().toLongOrNull() ?: 500000L
                GameAccessibilityService.minimumElixir = elixirInput.text.toString().toLongOrNull() ?: 500000L
                GameAccessibilityService.monitoring = true
                status.text = "Busca ativada. Abra o Clash of Clans e entre na busca de adversários."
            }
        }
        val stop = Button(this).apply {
            text = "Parar"
            setOnClickListener {
                GameAccessibilityService.monitoring = false
                status.text = "Busca parada."
            }
        }
        val info = TextView(this).apply {
            text = "Esta versão detecta o jogo e faz leitura OCR da tela para registrar números encontrados. A identificação confiável de ouro/elixir e o botão Pular precisam ser validados na tela real do seu S24. Ataque e posicionamento de tropas ainda não estão ativados nesta versão."
            textSize = 13f
            gravity = Gravity.CENTER
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            addView(title)
            addView(subtitle)
            addView(status)
            addView(TextView(this@MainActivity).apply { text = "Ouro mínimo"; textSize = 14f })
            addView(goldInput)
            addView(TextView(this@MainActivity).apply { text = "Elixir mínimo"; textSize = 14f })
            addView(elixirInput)
            addView(accessibility)
            addView(start)
            addView(stop)
            addView(info)
        }
        setContentView(layout)
        uiHandler.post(statusUpdater)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(statusUpdater)
        super.onDestroy()
    }
}
