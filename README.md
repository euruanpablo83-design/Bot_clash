# ClashFarm

Protótipo Android em Kotlin, em português, pensado para Galaxy S24 e Centro de Vila 14.

## Estado desta versão (0.1.0)

- Tela inicial em português.
- Atalho para habilitar o serviço de Acessibilidade do Android.
- Serviço limitado a observar eventos/textos acessíveis do pacote oficial do Clash of Clans.
- Botões para iniciar e parar o acompanhamento.
- GitHub Actions para compilar e publicar o APK de depuração como artefato.

Ainda não implementado: reconhecimento confiável de vilas e quantidades de recursos, decisão de alvo, execução de ataques, retorno à vila e melhoria automática de muros. Esta versão não toca na tela do jogo nem gasta recursos.

A automação de gameplay pode contrariar os termos do jogo e acarretar penalidades na conta. Use por sua conta e risco.

## Compilar

O workflow de GitHub Actions compila com JDK 17 e Android SDK 35. O APK aparece nos artefatos da execução.
