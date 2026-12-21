# Architettura Android

Il [modulo app](../app/src/main/kotlin/it/brancatelli/imagobook/android) contiene interfaccia, integrazioni Android e logica del client.

- `MainActivity` riceve i link di ritorno e apre il browser. `ImagoModel` espone lo stato tramite StateFlow, serializza il lavoro fuori dal thread grafico e annulla la pubblicazione di risposte precedenti alla disconnessione.
- `SessionStore` mantiene l’accesso in corso o la sessione in un file atomico escluso dai backup. Usa AES-GCM con chiave Android Keystore e un nuovo IV per ogni scrittura. Le preferenze conservano solo origine e identificativi pubblici. La callback deve corrispondere alla destinazione e allo state memorizzati entro dieci minuti.
- `OpenBook` usa un trasporto sostituibile nei test. Il client OkHttp delle API non segue redirect. `Timeline` convalida i link prima della lettura autenticata e continua finché trova nuovi post visivi o termina la paginazione. Conserva gli allegati non visivi nel modello e distingue autore e rilancio.
- `Home` usa una lista Compose e un pager per post. Il consenso è legato alla rappresentazione corrente. Uscendo dall’area visibile la copertura si ripristina. Su Android 12 e successivi è possibile mostrare la prima anteprima sfocata. Sulle versioni precedenti la copertura è opaca.
- `MediaView` usa Coil per le immagini e Media3 per il video attivo. Il player viene rilasciato uscendo dalla selezione o perdendo lo stato RESUMED. La riproduzione ricomincia senza audio.
