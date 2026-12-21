# Architettura Android

Il [modulo app](../app/src/main/kotlin/it/brancatelli/imagobook/android) contiene interfaccia, integrazioni Android e logica del client.

- `MainActivity` riceve i link di ritorno e apre il browser. `ImagoModel` espone lo stato tramite StateFlow, serializza il lavoro fuori dal thread grafico e annulla la pubblicazione di risposte precedenti alla disconnessione.
- `SessionStore` mantiene l’accesso in corso o la sessione in un file atomico escluso dai backup. Usa AES-GCM con chiave Android Keystore e un nuovo IV per ogni scrittura. Le preferenze conservano solo origine e identificativi pubblici. La callback deve corrispondere alla destinazione e allo state memorizzati entro dieci minuti.
- `OpenBook` usa un trasporto sostituibile nei test. Il client OkHttp delle API non segue redirect. `Timeline` convalida i link prima della lettura autenticata e continua finché trova nuovi post visivi o termina la paginazione. Conserva gli allegati non visivi nel modello e distingue autore e rilancio.
- `Home` usa la stessa istanza di `LazyListState` per lo scorrimento della lista, la visibilità dei post, la selezione del video attivo e la paginazione. Nei feed la copertura si ripristina quando il post esce dall’area visibile.
- Il CW protegge la **visualizzazione** del contenuto. Su Android 12 e successivi la copertura può caricare il primo `mediaPreviewUrl` e sfocarlo sul dispositivo. Per le foto questo URL può coincidere con `mediaUrl`, ad esempio per immagini remote o senza miniatura. Per i video serve un’anteprima distinta dal flusso. In assenza di anteprima utilizzabile e su versioni precedenti di Android la copertura è opaca.
- La copertura e il primo allegato condividono le proporzioni. Se mancano le dimensioni, il CW le ricava dall’anteprima appena disponibile. Nel feed misura anche la didascalia per riservarne lo spazio con righe neutre, senza esporre testo o link. In assenza sia delle dimensioni sia di un’anteprima si parte da un quadrato. Se il formato reale è diverso, il riquadro si adegua al caricamento.
- `MediaView` usa Coil per le immagini e Media3 per il video attivo. Il player viene rilasciato uscendo dalla selezione o perdendo lo stato RESUMED. La riproduzione ricomincia senza audio. Il comando audio compare solo quando Media3 seleziona una traccia sonora e riflette il volume del player. Il test strumentale copre sia una clip muta sia una con tono AAC.
- Per H.264, il selettore Media3 colloca il decoder dell’emulatore `c2.goldfish.h264.decoder` dopo gli altri decoder disponibili. Su Android 17 può inizializzarsi e poi fallire durante la decodifica. Il test strumentale `VideoPlaybackTest` verifica il primo fotogramma e la fine della riproduzione con una clip sintetica H.264 High 254 × 212 a 10 fps, inclusa solo nel pacchetto di test.

## Navigazione e stato condiviso

Le schermate mantengono stato e cursori indipendenti. `Browse` usa `SaveableStateHolder` per conservare la posizione della lista e dei caroselli durante la navigazione. Il dettaglio cerca l’allegato per ID anche se la posizione è cambiata. Il tasto Indietro annulla la lettura in corso e ripristina la schermata precedente. La disconnessione azzera la cronologia.

`ImagoModel` conserva le reazioni per ID del post. La revisione impedisce a una lettura iniziata prima della modifica di sovrascriverne l’esito. Durante una scrittura vengono ignorati ulteriori tocchi sullo stesso post. `Reactions` distingue il rifiuto, l’esito incerto e l’errore di rilettura dopo una conferma. La verifica chiede solo il dettaglio. Il conteggio resta sconosciuto finché il server non lo restituisce.

`Detail` trasferisce il consenso solo se ID, avviso, testo e allegati coincidono. Nel dettaglio il consenso dura durante la lettura del thread. Ricoprire il post annulla il caricamento e rimuove i commenti. `Discussion` ricostruisce le risposte dopo ogni pagina usando gli ID dei genitori, conserva gli orfani e interrompe i cicli. La rientranza visiva è limitata a tre livelli.

`Reading` usa CommonMark e testo nativo Compose per didascalie, biografie e commenti. I link HTTPS sono attivi nella lettura completa. Le immagini Markdown restano testo alternativo con collegamento esplicito. Gli allegati dei commenti sono collegamenti esterni.

Il riconoscimento di hashtag e menzioni avviene sul testo formattato e conserva gli stili. Esclude codice, immagini e indirizzi web. Un link Markdown HTTP(S) la cui etichetta è un solo hashtag apre il feed interno. La ricerca di un profilo parte solo al tocco della menzione. Ogni feed ha un proprio lettore e convalida i cursori secondo la sorgente.

Lo stato del follow è condiviso per profilo o hashtag e indipendente dalla disponibilità del feed. Il profilo personale non presenta il comando. Prima della modifica il client rilegge la relazione e si ferma se lo stato è cambiato. Una modifica non confermata richiede una nuova lettura. La disconnessione annulla le operazioni e scarta gli stati della sessione.

`ProfileHeader` allinea i pulsanti di follow e condivisione da 52 dp alla base del ritratto o del simbolo centrale da 88 dp. La barra mantiene il titolo centrato tra il pulsante Indietro e l’account. Il menu dell’account consente di aggiornare il feed e la relazione. I link nel testo conservano le azioni native Compose e usano uno sfondo temporaneo al tocco, al passaggio del puntatore o con il focus.
