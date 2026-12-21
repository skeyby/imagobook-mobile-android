# Architettura Android

Il [modulo app](../app/src/main/kotlin/it/brancatelli/imagobook/android) contiene interfaccia, integrazioni Android e logica del client.

- `MainActivity` riceve i link di ritorno e apre il browser. `ImagoModel` espone lo stato tramite StateFlow, serializza il lavoro fuori dal thread grafico e annulla la pubblicazione di risposte precedenti alla disconnessione.
- `SessionStore` mantiene l’accesso in corso o la sessione in un file atomico escluso dai backup. Usa AES-GCM con chiave Android Keystore e un nuovo IV per ogni scrittura. Le preferenze conservano solo origine e identificativi pubblici. La callback deve corrispondere alla destinazione e allo state memorizzati entro dieci minuti.
- `OpenBook` usa un trasporto sostituibile nei test. Il client OkHttp delle API non segue redirect. `Timeline` convalida i link prima della lettura autenticata e continua finché trova nuovi post visivi o termina la paginazione. Conserva gli allegati non visivi nel modello e distingue autore e rilancio.
- `Home` usa una lista Compose e un pager per post. Il consenso è legato alla rappresentazione corrente. Nei feed la copertura si ripristina quando il post esce dall’area visibile. Su Android 12 e successivi è possibile mostrare la prima anteprima sfocata. Sulle versioni precedenti la copertura è opaca.
- `MediaView` usa Coil per le immagini e Media3 per il video attivo. Il player viene rilasciato uscendo dalla selezione o perdendo lo stato RESUMED. La riproduzione ricomincia senza audio.

## Navigazione e stato condiviso

Le schermate mantengono stato e cursori indipendenti. `Browse` usa `SaveableStateHolder` per conservare la posizione della lista e dei caroselli durante la navigazione. Il dettaglio cerca l’allegato per ID anche se la posizione è cambiata. Il tasto Indietro annulla la lettura in corso e ripristina la schermata precedente. La disconnessione azzera la cronologia.

`ImagoModel` conserva le reazioni per ID del post. La revisione impedisce a una lettura iniziata prima della modifica di sovrascriverne l’esito. Durante una scrittura vengono ignorati ulteriori tocchi sullo stesso post. `Reactions` distingue il rifiuto, l’esito incerto e l’errore di rilettura dopo una conferma. La verifica chiede solo il dettaglio. Il conteggio resta sconosciuto finché il server non lo restituisce.

`Detail` trasferisce il consenso solo se ID, avviso, testo e allegati coincidono. Nel dettaglio il consenso dura durante la lettura del thread. Ricoprire il post annulla il caricamento e rimuove i commenti. `Discussion` ricostruisce le risposte dopo ogni pagina usando gli ID dei genitori, conserva gli orfani e interrompe i cicli. La rientranza visiva è limitata a tre livelli.

`Reading` usa CommonMark e testo nativo Compose per didascalie, biografie e commenti. I link HTTPS sono attivi nella lettura completa. Le immagini Markdown restano testo alternativo con collegamento esplicito. Gli allegati dei commenti sono collegamenti esterni.
