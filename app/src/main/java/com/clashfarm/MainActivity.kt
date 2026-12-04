package com.clashfarm

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val title = TextView(this).apply { text = "ClashFarm"; textSize = 28f; gravity = Gravity.CENTER }
        val subtitle = TextView(this).apply {
            text = "Protótipo para Galaxy S24 • Centro de Vila 14\nIdioma: Português"
            textSize = 16f; gravity = Gravity.CENTER
        }
        val status = TextView(this).apply {
            text = "Status: aguardando configuração da Acessibilidade"
            textSize = 15f; gravity = Gravity.CENTER
        }
        val accessibility = Button(this).apply {
            text = "Ativar Acessibilidade"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val start = Button(this).apply {
            text = "Iniciar acompanhamento"
            setOnClickListener {
                GameAccessibilityService.monitoring = true
                status.text = "Status: acompanhamento ativado. Abra o Clash of Clans."
            }
        }
        val stop = Button(this).apply {
            text = "Parar acompanhamento"
            setOnClickListener {
                GameAccessibilityService.monitoring = false
                status.text = "Status: acompanhamento parado."
            }
        }
        val info = TextView(this).apply {
            text = "Esta primeira versão verifica eventos e textos acessíveis na tela do jogo. Reconhecimento de vilas, seleção de alvos e execução automática de ataques ainda precisam ser implementados e testados. Esta versão não realiza ataques nem gasta recursos."
            textSize = 14f; gravity = Gravity.CENTER
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(28, 36, 28, 36)
            addView(title); addView(subtitle); addView(status)
            addView(accessibility); addView(start); addView(stop); addView(info)
        }
        setContentView(layout)
    }
}
