# Android Guardian — 0.1 (fundação)

Projeto Android de código aberto para inventário e diagnóstico de serviços que dependem de permissões especiais.

## O que esta primeira versão faz
- Mostra os serviços de acessibilidade instalados e se seus componentes aparecem na lista de serviços habilitados pelo Android.
- Mostra os serviços de leitura de notificações encontrados e se aparecem na lista de acesso a notificações.
- Informa se o serviço Shizuku está disponível no momento.
- Permite atualizar manualmente o diagnóstico.

## O que ainda não faz
- Não impede o Android ou o fabricante de encerrar serviços.
- Não reativa permissões especiais silenciosamente.
- Não mantém monitoramento permanente em segundo plano.
- Ainda não executa comandos privilegiados via Shizuku.

Essas limitações são intencionais nesta versão: primeiro validamos a leitura dos estados; depois implementamos monitoramento e recuperação autorizada.

## Requisitos
- Android Studio compatível com Android Gradle Plugin 8.13.2.
- JDK 17.
- Android SDK Platform 36.
- Shizuku instalado para testar o indicador de disponibilidade Shizuku (opcional).

## Como abrir
1. Clone o repositório ou baixe o ZIP do GitHub e extraia-o.
2. Abra a pasta do projeto no Android Studio.
3. Aguarde o Gradle sincronizar.
4. Conecte um aparelho Android ou emulador.
5. Execute o módulo `app`.

## Privacidade
A versão 0.1 não envia dados para a internet e não possui permissão de internet. As informações são consultadas localmente no aparelho.

## Estado do projeto
Versão inicial de desenvolvimento, ainda sem compilação ou teste confirmado em aparelho real. Android 10 ou superior (minSdk 29). A leitura de uma autorização não comprova que o serviço esteja conectado ou funcionando.

## Identificador
`org.androidguardian.app`

## Licença
MIT — veja `LICENSE`.
