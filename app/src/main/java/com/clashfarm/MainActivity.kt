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
    private var statusView: TextView? = null
    private val statusUpdater = object : Runnable {
        override fun run() {
            statusView?.text = "Status: ${GameAccessibilityService.latestStatus}"
            uiHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = TextView(this).apply {
            text = "ClashFarm 0.9.0"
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
            setText(GameAccessibilityService.minimumGold.toString())
        }
        val elixirInput = EditText(this).apply {
            hint = "Elixir mínimo (ex.: 500000)"
            inputType = 2
            setText(GameAccessibilityService.minimumElixir.toString())
        }
        val accessibility = Button(this).apply {
            text = "Abrir configurações de Acessibilidade"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val start = Button(this).apply {
            text = "Iniciar busca automática"
            setOnClickListener {
                GameAccessibilityService.minimumGold = goldInput.text.toString().toLongOrNull() ?: 500000L
                GameAccessibilityService.minimumElixir = elixirInput.text.toString().toLongOrNull() ?: 500000L
                GameAccessibilityService.waitingForReturn = false
                GameAccessibilityService.navigatingToSearch = true
                GameAccessibilityService.monitoring = true
                GameAccessibilityService.latestStatus = "Automação ativada. Abrindo Clash of Clans..."
                try {
                    val gameIntent = packageManager.getLaunchIntentForPackage("com.supercell.clashofclans")
                    if (gameIntent == null) {
                        GameAccessibilityService.latestStatus = "Clash of Clans não encontrado. Verifique se está instalado."
                    } else {
                        gameIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(gameIntent)
                    }
                } catch (e: Exception) {
                    GameAccessibilityService.latestStatus = "Não foi possível abrir o Clash of Clans."
                }
            }
        }
        val stop = Button(this).apply {
            text = "Parar"
            setOnClickListener {
                GameAccessibilityService.monitoring = false
                GameAccessibilityService.waitingForReturn = false
                GameAccessibilityService.navigatingToSearch = false
                GameAccessibilityService.latestStatus = "Automação parada."
            }
        }
        val info = TextView(this).apply {
            text = "A versão 0.9.0 abre o Clash of Clans ao iniciar e testa a navegação automática Batalha → Procurar partida → Atacar, a leitura dos recursos e o toque em Voltar ao fim da batalha. Deixe o jogo na vila inicial ao iniciar. A soltura automática de Super Servos, heróis e máquina de cerco ainda não está implementada; quando encontrar uma vila válida, faça o ataque manualmente."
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