# Checklist di allineamento Android a ImagoBook iOS

Confronto dei checkout locali. Partenza Android `f0c2a56` del 22 dicembre 2026 alle 21:00:11, ora di Helsinki. Arrivo iOS `7c6033e` del 28 dicembre alle 00:55:39. I 17 commit successivi sono raggruppati per comportamento finale. Le caselle indicano le attività svolte nel client. Le prove su dispositivi fisici e le attività rinviate restano separate.

## 0. Punto di partenza

- [x] Confrontare [baseline Android](api-baseline.json) e OpenAPI. La baseline di partenza corrisponde a OpenBook `a245ebeb` (61 operazioni). La specifica locale coincide con la baseline iOS (69 operazioni, SHA-256 `715b01cdf87c5ebfda334f8b76a9dd56a45e0d56bfd6a1ab5a1940bb06efb38a`). Restano entrambe `0.1.0-draft`. Nessuna operazione rimossa.
- [x] Verificare che dominio senza schema, rifiuto di schemi incompleti e porte errate e recupero da `invalid_client` esistano già. Android ha anche lettura dei thread, caroselli dei commenti, condivisione esterna di profili e hashtag e aggiornamento della schermata corrente tramite trascinamento.
- [x] Distinguere il codice locale dal commit. Il supporto JPEG Ultra HDR e AVIF PQ/HLG con i test era nel working tree Android e ora è incluso in `5d7163e`. L'HDR iniziale iOS (`14481db`) precede il confronto.
- [x] Consolidare HDR. 36 test unitari e 10 su Android 17, inclusi HTTP 429 e fullscreen dopo ripetizione su emulatore isolato. Build debug e lint senza errori.
- [ ] Verificare la luminosità HDR su hardware compatibile.

## 1. Compatibilità e protezione dei contenuti

Riferimenti iOS `6122b54`, `4179a3b`, `5569d2f`, `49b9586`. Primo blocco eseguibile senza scelte di prodotto.

- [x] In `Timeline.kt` gestire `personStatus` anche negli autori compatti, inclusi rilanci e commenti. Per `deleted` nascondere identità, avatar e navigazione anche con vecchi valori presenti. Distinguere inattivi, sconosciuti e campo assente. Verificare nome e username vuoti.
- [x] In `Discussion.kt` trattare `commentHidden` prima di costruire autore e allegati. Conservare posizione e risposte, senza profilo, testo originale, link, media o azioni. Una copia oscurata successiva deve sostituire quella visibile anche se l'ID è già noto.
- [x] Verificare `postCW=true` senza motivo, con testo vuoto o nullo. Coprire tutto il carosello, didascalia, metadati, citazioni e discussione. Prima del consenso ammettere solo la prima anteprima sfocata consentita. Invalidare il consenso se cambia la rappresentazione protetta.
- [x] Riconciliare il dettaglio canonico con Home, profili e hashtag, preservando posizione, rilancio e selezione. Evitare che vecchie pagine ripristinino contenuti, reazioni o permessi superati. Rimuovere contenuti non più accessibili su 403/404, gestire il 401 come problema di sessione e conservare le righe per errori temporanei.
- [x] Testare refresh durante paginazione, ripartenza dalla prima pagina dopo errore e isolamento tra feed. Conservare la distinzione Android tra aggiornamento locale e comando esplicito «Aggiorna Home».
- [x] Rivedere esempi, errori, sicurezza e paginazione del contratto. Aggiornare [copertura REST](API_COVERAGE.md), fixture e baseline con `--record` solo dopo gli adattamenti e i test. Distinguere le operazioni censite da quelle implementate.

Verificati contratto, 38 test unitari, 19 test su emulatore, build debug e lint.

## 2. Lingue

Riferimenti iOS `6122b54`, `ecb05b8`, `4179a3b`, `24bfa25`.

- [x] Inglese predefinito, italiano e finlandese. Inviare `Accept-Language` coerente con la lingua dell'app su REST, registrazione, token e multipart. Lasciare browser e media al sistema. Tollerare risposte senza intestazioni linguistiche.

Verificate tre lingue e fallback, 39 test unitari, 13 su emulatore, build e lint. Il selettore per app richiede Android 13.

## 3. Foto e dettaglio

Riferimenti iOS `68a1a36`, `ff6bbb8`, `d3b45ac`, `4179a3b`, `49b9586`.

- [x] Allineare il feed a iOS. Android usa prima `mediaPreviewUrl`, poi `mediaUrl` in dettaglio. iOS usa subito `mediaUrl` per le foto visibili. Il server può servire AVIF HDR anche a piena risoluzione. Mantenere separati poster video e copertine protette.
- [x] Limitare download, memoria e decodifiche concorrenti. Su iOS il riferimento è 64 MiB su disco e ridimensionamento oltre 64 megapixel. Misurare il comportamento di Coil su Android economico, con originale troppo grande, preview distinta, rete lenta e rotazione. Evitare cicli di ripiego.
- [x] Zoom temporaneo 1–6× e spostamento a due dita sulla stessa foto, rientro al rilascio, movimento ridotto e alternativa accessibile. Tocco singolo nel feed per aprire il dettaglio sulla foto selezionata, doppio per il Mi piace. Verificare conflitti con swipe, frecce e ritorno al feed.
- [x] Mostrare data locale, applicazione e piattaforma dichiarate, località disponibile e collegamenti agli altri allegati. Preservare i cursori originali. Visualizzare `mediaExif` della sola foto selezionata senza duplicare marche o unità. Nessuna estrazione GPS o modifica degli upload.
- [x] Mostrare un solo livello di `postQuotedPost` pubblico o non in elenco con consenso indipendente. Ignorare riferimenti malformati e autocitazioni. Aprire l'originale su richiesta. I media citati non rendono fotografico il post esterno.
- [x] Verificare Markdown per blocchi, liste, citazioni, codice e testo simile a HTML. Nell'anteprima solo hashtag e menzioni sono azioni autonome. Nessun download implicito.

Verificati 42 test unitari e 25 casi su emulatore tra esecuzioni, inclusi zoom, selezione, HDR, avvisi e EXIF. Il limite di 64 MiB è testato con una sorgente simulata.

- [ ] Misurare memoria e tempi su un telefono economico e rete lenta.

## 4. Interazioni da tenere separate dalla creazione dei post

Riferimenti iOS `68a1a36`, `d3b45ac`. Queste operazioni esistevano già nel contratto Android.

- [x] Commento testuale di primo livello con Markdown e menzioni tramite `POST /posts/{postId}/comments`. Email verificata e post idoneo. Preservare bozza su errore, deduplicare il 201 con pagine in volo e rispettare il ripristino della copertura.
- [x] Rilancio e ritiro confermati tramite `PUT/DELETE /posts/{postId}/announce`. Usare `postDirectAnnounced`, distinguere le citazioni, consentire il ritiro dopo restrizioni e rileggere dopo un esito incerto.
- [x] Condivisione esterna del post tramite Android e invio privato di post, profilo o hashtag tramite `POST /persons/{personId}/messages`. Ricerca da due caratteri, escludere sé stessi, duplicati e account indisponibili. Un destinatario, un riferimento, testo facoltativo. Il 201 conferma il salvataggio locale.
- [x] Testare doppi tocchi, cambio account, vecchie risposte, assenza di reinvii automatici e risposte di successo con corpo illeggibile.

Verificati 46 test unitari, 17 test di navigazione e interazione su emulatore, build e lint. Trasporto simulato, nessun invio reale.

## 5. Impostazioni e moderazione

iOS `ecb05b8`, `4179a3b`, `24bfa25`. Percorsi relativi a `/rest/v1`.

- [x] Impostazioni dal menu account. Estendere la lettura di `GET /instance` con nome, icona, descrizione, regole, privacy, contatto ed email. Validare link e distinguere assistenza dell'app, disconnessione locale e cancellazione.
- [x] **Segnalazioni (2)** — `POST /posts/{postId}/reports` e `POST /posts/{postId}/comments/{commentId}/reports`. Motivo obbligatorio, dettagli fino a 1000 caratteri, conferma 204. Escludere contenuti propri, diretti, oscurati e autori eliminati. Testare duplicati e 429.
- [x] **Blocchi (4)** — `GET/PUT/DELETE /persons/{personId}/block` e `GET /me/blocks` paginato. Conferma esplicita, separare `blocking` da `blockedBy`, riconciliare follow, richieste, rilanci, commenti e feed. Sbloccare non ripristina i follow. Testare risposte tardive e istanze precedenti.

Verificati 50 test unitari, 17 test su emulatore, controllo REST, build e lint. Segnalazioni, blocchi e sblocchi simulati.

## 6. Cancellazione account

- [x] **Cancellazione account (2)** — `POST /me/delete/code` e `POST /me/delete`. Flusso isolato, conferma finale, otto cifre ASCII, massimo dieci minuti, stesso token. Invalidare su cambio sessione o rinnovo. Solo 204 finale conferma la cancellazione. Test simulati per scadenza, esito incerto e pulizia locale, senza cancellazioni reali.

Verificati codice ASCII, scadenza, rotazione, stato incerto, annullamento della conferma e rimozione della sessione con trasporto simulato. Nessuna cancellazione reale.

### Revisione visiva dopo le fasi 1–6

- [x] Menu account con ingranaggio e separatore. Impostazioni a pagina intera con profilo, istanza, app e accesso. Disconnessione solo in Impostazioni.
- [x] Paragrafi Markdown e link in evidenza. Azioni sulla foto in dettaglio, dati di provenienza allineati a destra e scheda EXIF conservata.
- [x] AVIF HDR RGB a matrice identità con verifica dei colori e del ridimensionamento.
- [x] Menu del profilo con condivisioni e blocco, link violetti e sfondo traslucido dell’autore adattato al tema.
- [x] Icona di scatto più grande e pubblico del post nelle tre lingue, senza modifiche ai valori REST.

## 7. Pubblicazione dei post

Riferimenti iOS `60c6622`, `478d3f6`, `d3b45ac`, `5caaa49`, `5569d2f`.

- [x] Carosello ordinato foto/video, aggiunta e rimozione, testo alternativo per elemento, didascalia e pubblico comuni. Rileggere i limiti dell'istanza e validare l'intera bozza.
- [x] Multipart con file numerati, progresso in byte, annullamento, file temporanei vivi fino alla conclusione. Distinguere 201 da 202 per l'intero carosello con video. Coordinare il refresh Home con la paginazione.
- [x] Avviso facoltativo comune, motivo facoltativo fino a 255 scalari Unicode, `postGenerator` con piattaforma Android e versione pubblica. Tenere separati posizione attuale opt-in ed EXIF. La lettura EXIF su iOS non implica l'invio di nuovi campi.

## Verifica e confini

Per ogni blocco aggiornare [architettura](ARCHITECTURE.md) e test pertinenti. Usare trasporto simulato, esempi ufficiali, `python3 Scripts/check_api.py`, `./gradlew testDebugUnitTest assembleDebug lintDebug` e test strumentali su emulatore. Verificare TalkBack, temi, rotazione e ritorno alla schermata precedente. Tenere distinta la verifica fisica HDR.

I commit `b69dfed`, `71fc034`, `b27f749`, `ae285bb` e `7c6033e` riguardano build, privacy Apple e guide. Riprendere le spiegazioni su EXIF e posizione nella documentazione Android. Valutare screenshot e scheda Google Play in fase di distribuzione. Nessun porting di configurazioni Apple. Fuori dalla parità iOS attuale restano inbox, notifiche, ricerca generale, creazione di citazioni e risposte annidate in scrittura.

### Esito della verifica completa della fase 7

- [x] Controllo OpenAPI, collegamenti relativi e spaziatura.
- [x] 273 risorse testuali per lingua con parametri corrispondenti.
- [x] Build debug, lint (0 errori, 10 avvisi) e 61 test unitari.
- [x] 74 test strumentali su emulatore Android 17, inclusa CameraX con fotocamera sintetica, nessun test saltato. Le operazioni di rete sono simulate.
- [x] Controllo visivo del nome dell’autore nei due temi e test dei colori AVIF PQ e HLG.
- [x] Selezione simulata di foto e video, aggiunta di un secondo scatto, riordino con testo alternativo, avviso comune, interruzione e gestione dell’esito incerto. Nessuna pubblicazione reale.
- [ ] Collaudo su istanza di prova e dispositivo fisico. Nessuna operazione distruttiva su account reali fa parte dei test automatici.
