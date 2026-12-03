# Modo sem root / Root-free mode

**PT-BR** · [English](#english)

O app agora funciona sozinho em qualquer Samsung com One UI 7 / 8 (Android 15+), **sem root, sem LSPosed e sem ADB**. O visual é o mesmo do módulo: a mesma pílula, os mesmos cards, animações e configurações, porque o código de desenho é exatamente o mesmo.

## Como instalar

1. Baixe o `DynamicIsland-noroot.apk` na release **noroot-latest** do repositório e instale.
   Se já tinha a versão LSPosed instalada, desinstale antes (as assinaturas são diferentes).
2. Abra o app. Na tela inicial aparece o cartão **Permissões**:
   - **Mostrar a ilha (Acessibilidade)** – obrigatória. Desenha a ilha sobre a barra de status.
   - **Acesso às notificações** – obrigatória. Chamadas, música, timers, navegação, downloads, mensagens.
   - Telefone, Dispositivos próximos, Microfone e Bateria sem restrições – opcionais.
3. Se a chave da Acessibilidade estiver cinza ("configuração restrita"): **Configurações > Aplicativos > Dynamic Island > ⋮ > Permitir configurações restritas**, depois ative de novo.
4. Recomendado: **Configurações > Notificações > Estilo do pop-up de notificação > Resumido**, para a mensagem aparecer só na ilha e não em dobro.

## Como funciona

| Dentro do System UI (LSPosed) | Sem root |
|---|---|
| Janela `TYPE_STATUS_BAR_SUB_PANEL` | Janela `TYPE_ACCESSIBILITY_OVERLAY` do serviço de acessibilidade (fica acima da barra de status e do recorte da câmera) |
| Lista de notificações do System UI | `NotificationListenerService` (mesmos snapshots entregues ao `IslandController`) |
| `OngoingActivityDataHelper` da Now Bar | `OngoingStore`, preenchido a partir das notificações ao vivo da One UI (extras `android.ongoingActivityNoti.*`, timers, navegação, gravador) |
| Sessões de mídia do sistema | `MediaSessionManager` com o componente do listener |
| Estado da barra (tela bloqueada, AOD, tela cheia, painel puxado) | Broadcasts de tela, `KeyguardManager`, insets da janela e janelas da acessibilidade |
| Arrastar a pílula para baixo abre o painel | `performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)` |
| Reiniciar System UI (root) | Reiniciar ilha (encerra o processo `:island`; o sistema o religa) |

A ilha roda no processo próprio `:island`; as configurações chegam pelo `SettingsProvider` do app, como antes.

## Limitações sem root

- A cápsula da Now Bar e o pop-up de notificação da One UI **não podem ser escondidos**: a ilha fica por cima deles. Use o estilo de pop-up "Resumido".
- Os ícones da barra de status também não podem ser escondidos: a pílula mede onde eles estão (pela acessibilidade, só a posição, nunca o texto) e fica no espaço livre ao redor da câmera.
- A animação de carregamento da One UI não pode ser escondida, então o pop-up de carregamento da ilha vem desligado (Eventos > Carregamento liga de novo).
- Mudanças nas configurações reconstroem a janela da ilha na hora, para a aparência nova valer em tudo.
- Responder mensagens direto na ilha abre a conversa no app (uma sobreposição de acessibilidade não recebe o teclado).
- Os cards dentro do painel de notificações, o estilo "pop-up do sistema" e a animação de carregamento da Samsung dependem dos ganchos no System UI e ficam desligados.
- Câmera/microfone em uso e o material "fosco" dependem de APIs do sistema que um app pode não ter; quando faltam, a ilha usa o visual clássico.
- Se a detecção de tela cheia esconder a ilha quando não deveria, ative **Comportamento > Mostrar em tela cheia**.

---

## English

The app now also runs on its own on Samsung One UI 7 / 8 (Android 15+), **without root, LSPosed or ADB**, with the same look (the drawing code is unchanged). Install `DynamicIsland-noroot.apk` from the **noroot-latest** release, open the app and allow the two required permissions on the home page (Accessibility, to draw the island above the status bar; Notification access, for the content). On a sideloaded APK, allow *restricted settings* from the app's info page first if Android greys out the accessibility switch.

Without root, One UI's own Now Bar capsule and heads-up banner cannot be hidden (choose the *Brief* notification pop-up style), replies open the conversation, and the shade cards / system-popup style stay off. The LSPosed module is unchanged: inside System UI the app's `Application` never runs, so `Standalone.ACTIVE` stays false and every hook works as before.
