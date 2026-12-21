# Architettura Android

Il [modulo app](../app/src/main/kotlin/it/brancatelli/imagobook/android) contiene interfaccia, integrazioni Android e logica del client.

- `MainActivity` riceve i link di ritorno e apre il browser. `ImagoModel` espone lo stato tramite StateFlow, serializza il lavoro fuori dal thread grafico e annulla la pubblicazione di risposte precedenti alla disconnessione.
- `SessionStore` mantiene l’accesso in corso o la sessione in un file atomico escluso dai backup. Usa AES-GCM con chiave Android Keystore e un nuovo IV per ogni scrittura. Le preferenze conservano solo origine e identificativi pubblici. La callback deve corrispondere alla destinazione e allo state memorizzati entro dieci minuti.
- `OpenBook` usa un trasporto sostituibile nei test. Il client OkHttp delle API non segue redirect. `Timeline` convalida i link prima della lettura autenticata e continua finché trova nuovi post visivi o termina la paginazione. Conserva gli allegati non visivi nel modello e distingue autore e rilancio.
- `Home` usa la stessa istanza di `LazyListState` per lo scorrimento della lista, la visibilità dei post, la selezione del video attivo e la paginazione. Nei feed la copertura si ripristina quando il post esce dall’area visibile.
- Il CW protegge la **visualizzazione** del contenuto. Su Android 12 e successivi la copertura può caricare il primo `mediaPreviewUrl` e sfocarlo sul dispositivo. Per le foto questo URL può coincidere con `mediaUrl`, ad esempio per immagini remote o senza miniatura. Per i video serve un’anteprima distinta dal flusso. In assenza di anteprima utilizzabile e su versioni precedenti di Android la copertura è opaca.
- La copertura e il primo allegato condividono le proporzioni. Se mancano le dimensioni, il CW le ricava dall’anteprima appena disponibile. Nel feed misura anche la didascalia per riservarne lo spazio con righe neutre, senza esporre testo o link. In assenza sia delle dimensioni sia di un’anteprima si parte da un quadrato. Se il formato reale è diverso, il riquadro si adegua al caricamento.
- `MediaView` usa Coil per le immagini e Media3 per il video attivo. Il player viene rilasciato uscendo dalla selezione o perdendo lo stato RESUMED. La riproduzione ricomincia senza audio. Il comando audio compare solo quando Media3 seleziona una traccia sonora e riflette il volume del player. Il test strumentale copre sia una clip muta sia una con tono AAC.
- `VideoSurface` collega lo stesso lettore Media3 alla vista nel post o alla finestra a schermo intero. Il pulsante di Media3 e Indietro riportano al post o alla bozza mantenendo tempo, pausa e audio. La X nasconde i controlli. L’occhio barrato ripristina il CW, chiude la finestra e rilascia il lettore.
- Durante la rotazione Compose ridimensiona la schermata senza ricreare l’Activity. Il feed mantiene in composizione il post a schermo intero ed esclude gli altri video dalla riproduzione. All’uscita torna a scegliere il video in base alla visibilità. Lo schermo resta acceso durante la riproduzione a schermo intero.
- Per H.264, il selettore Media3 colloca il decoder dell’emulatore `c2.goldfish.h264.decoder` dopo gli altri decoder disponibili. Su Android 17 può inizializzarsi e poi fallire durante la decodifica. Il test strumentale `VideoPlaybackTest` verifica il primo fotogramma e la fine della riproduzione con una clip sintetica H.264 High 254 × 212 a 10 fps, inclusa solo nel pacchetto di test.

## Navigazione e stato condiviso

Le schermate mantengono stato e cursori indipendenti. `Browse` usa `SaveableStateHolder` per conservare la posizione della lista e dei caroselli durante la navigazione. Il dettaglio cerca l’allegato per ID anche se la posizione è cambiata. Il tasto Indietro annulla la lettura in corso e ripristina la schermata precedente. La disconnessione azzera la cronologia.

`ImagoModel` conserva le reazioni per ID del post. La revisione impedisce a una lettura iniziata prima della modifica di sovrascriverne l’esito. Durante una scrittura vengono ignorati ulteriori tocchi sullo stesso post. `Reactions` distingue il rifiuto, l’esito incerto e l’errore di rilettura dopo una conferma. La verifica chiede solo il dettaglio. Il conteggio resta sconosciuto finché il server non lo restituisce.

`Detail` trasferisce il consenso solo se ID, avviso, testo e allegati coincidono. Nel dettaglio il consenso dura durante la lettura del thread. Ricoprire il post annulla il caricamento e rimuove i commenti. `Discussion` ricostruisce le risposte dopo ogni pagina usando gli ID dei genitori, conserva gli orfani e interrompe i cicli. La rientranza visiva è limitata a tre livelli.

`Reading` usa CommonMark e testo nativo Compose per didascalie, biografie e commenti. I link HTTPS sono attivi nella lettura completa. Le immagini Markdown restano testo alternativo con collegamento esplicito. Gli allegati dei commenti sono collegamenti esterni.

Il riconoscimento di hashtag e menzioni avviene sul testo formattato e conserva gli stili. Esclude codice, immagini e indirizzi web. Un link Markdown HTTP(S) la cui etichetta è un solo hashtag apre il feed interno. La ricerca di un profilo parte solo al tocco della menzione. Ogni feed ha un proprio lettore e convalida i cursori secondo la sorgente.

Lo stato del follow è condiviso per profilo o hashtag e indipendente dalla disponibilità del feed. Il profilo personale non presenta il comando. Prima della modifica il client rilegge la relazione e si ferma se lo stato è cambiato. Una modifica non confermata richiede una nuova lettura. La disconnessione annulla le operazioni e scarta gli stati della sessione.

`ProfileHeader` allinea i pulsanti di follow e condivisione da 52 dp alla base del ritratto o del simbolo centrale da 88 dp. La barra mantiene il titolo centrato tra il pulsante Indietro e l’account. Il menu dell’account consente di aggiornare il feed e la relazione. I link nel testo conservano le azioni native Compose e usano uno sfondo temporaneo al tocco, al passaggio del puntatore o con il focus.

## Pubblicazione

Il pulsante fotocamera della Home apre una schermata separata. Il feed conserva la posizione e rilascia il video attivo. Il selettore Android fornisce un solo elemento. Per lo scatto e la registrazione l’app di sistema riceve un URI temporaneo tramite `FileProvider`.

In “Nuovo post” la barra con Annulla e Pubblica resta visibile durante lo scorrimento. L’anteprima conserva le proporzioni del contenuto e occupa la larghezza disponibile fino a 720 dp. Didascalia e testo alternativo condividono la cornice del feed. Se il testo alternativo supera i 1000 caratteri, un avviso appare sotto il campo e l’invio si disattiva.

Visibilità e posizione sono raggruppate sotto l’anteprima. ImagoBook chiede il permesso di posizione approssimativa solo attivando “Posizione attuale”. Quando il provider di rete è disabilitato, può usare il GPS con lo stesso permesso. Durante la ricerca si può modificare la bozza o spegnere l’interruttore per annullare la richiesta. In caso di rifiuto, localizzazione disattivata o posizione indisponibile, l’interruttore si spegne e un messaggio accanto al controllo spiega il problema. Si può pubblicare senza aggiungere la città.

`PostComposer` conserva la bozza nel ViewModel e un file temporaneo nella cache privata. L’uscita richiede conferma per le bozze non pubblicate. La chiusura, il cambio di sessione e il nuovo avvio del processo rimuovono i file temporanei. Gli originali della libreria rimangono invariati. Per HEIC/HEIF la copia viene convertita in JPEG con qualità 94 e, se necessario, ridimensionata entro il minore tra 16 megapixel e il limite calcolato dalla memoria disponibile. Gli altri file possono conservare i metadati incorporati.

`OpenBook` verifica i limiti prima di inviare il file in streaming con una sola richiesta multipart. Un 201 resta una conferma anche con corpo illeggibile. Nel caso 202 la ricevuta resta distinta dalla pubblicazione. Il controllo automatico avviene ogni cinque secondi solo con la ricevuta in primo piano e si arresta in caso di errore. È possibile controllare manualmente. Un esito incerto conserva la bozza, avverte del rischio di duplicati e richiede una scelta esplicita prima di consentire un altro invio.
