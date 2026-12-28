# Copertura REST Android

Il contratto di riferimento è `../openbook/docs/api/openapi.json`. L’inventario completo del server è nella [baseline](api-baseline.json).

| Operazione | Utilizzo |
| --- | --- |
| `POST /oauth/register` | Registra un client pubblico per origine HTTPS. Conserva il client ID dopo il 201, anche alla disconnessione. |
| `/oauth/authorize` | Percorso di autorizzazione definito nello schema OAuth. Browser, scope `api`, codice, state casuale e PKCE S256. |
| `POST /oauth/token` | Scambio del codice o rinnovo in formato form. Il 200 deve contenere un Bearer valido con scadenza. Conserva il refresh token precedente se il rinnovo non ne restituisce uno nuovo. |
| `GET /rest/v1/me` | Identità dal campo `myPerson`. Il menu distingue caricamento ed errore e ripete la sola lettura dell’identità su richiesta. |
| `GET /rest/v1/instance` | Prima della selezione dalla libreria, degli scatti aggiuntivi e di ogni invio legge i quattro valori di `instanceUploadLimits`. Verifica numero, dimensione del singolo allegato, disponibilità del video e lunghezza del multipart completo. Limiti mancanti o non validi bloccano l’invio. |
| `POST /rest/v1/posts` | Multipart con parte JSON `post` senza nome file e parti binarie `attachment1`, `attachment2` e successive, una per elemento di `postAttachments` in ordine. Testo alternativo per elemento, didascalia anche vuota, visibilità esplicita e coordinate facoltative. Se il post è sensibile invia `postCW: true` e l’eventuale `postCWText` non vuoto. Il 201 conferma la pubblicazione, il 202 conferma solo la presa in carico. Nessuna ripetizione automatica. |
| `GET /rest/v1/postPublication/{postPublicationId}` | Controllo manuale e periodico a ricevuta aperta. Ricostruisce l’URL sull’istanza autenticata e verifica l’ID restituito. Un errore di lettura conserva la ricevuta. Solo lo stato `failed` riabilita la bozza dopo il 202. |
| `GET /rest/v1/posts` | Timeline personale con `engine=timeline`, `sort=postTimelineAt`, `direction=desc` e `limit=20`. Segue i link verificati e conserva i cursori originali. |
| `GET /rest/v1/persons/{personId}` | Profilo dell’autore o del proprio account identificato da `/me`. Verifica l’identificativo restituito. Usa `personStatus`, `personAttributes.personSuspended` e `personAttributes.personFollowApproval` per le nuove richieste di follow. |
| `GET /rest/v1/persons/{personId}/posts` | Post e rilanci visibili sull’istanza, ordinati per `postTimelineAt` decrescente. Richiede `after` e `afterAt` nelle continuazioni. Rifiuta `engine`, `limit` e cambi di profilo. |
| `GET /rest/v1/search` | Invia la menzione completa in `q` e `type=profile`. Richiede un unico ID per nome utente e dominio esatti, ignorando le maiuscole. Verifica nuovamente l’handle sul profilo. |
| `GET /rest/v1/hashtags/{tag}/posts` | Nome minuscolo senza cancelletto. Ordine decrescente per `postPublishedAt`, limite 20 e cursore `after`. Rifiuta `engine`, `afterAt` e cambi di hashtag. |
| `GET/PUT/DELETE /rest/v1/persons/{personId}/follow` | Stato in uscita. GET 200 con `none`, `pending` o `accepted`. PUT senza corpo, 200 o 201 con `pending` o `accepted`. Solo DELETE 204 conferma la revoca o il ritiro. |
| `GET/PUT/DELETE /rest/v1/hashtags/{tag}/follow` | Come per i profili, con i soli stati `none` e `accepted`. La lettura non crea tag. La richiesta esplicita di follow può crearli. |
| `GET /rest/v1/posts/{postId}` | Dettaglio canonico, verifica dell’identificativo e riconciliazione dei Mi piace. Il contesto del rilancio resta quello del feed di partenza. |
| `PUT /rest/v1/posts/{postId}/like` | Aggiunge Mi piace senza payload. Solo 201 e 204 confermano lo stato. |
| `DELETE /rest/v1/posts/{postId}/like` | Rimuove Mi piace senza payload. Solo 204 conferma la rimozione. Il 404 resta un errore. |
| `GET /rest/v1/posts/{postId}/comments` | Commenti in lettura con `limit=20`, `sort=commentPublishedAt`, `direction=asc`. Verifica `commentPostId` su ogni risposta e segue il cursore `after` senza `afterAt`. Il campo facoltativo `commentAttachments` fornisce i media del carosello e gli altri file collegati. Un 404 richiede di ricontrollare il post. Un 405 o 501 indica commenti non supportati. |

Un 401 sulle letture richiede un nuovo accesso. Un errore `invalid_client` invalida la registrazione locale per l’istanza interessata. Un 422 in paginazione consente di ricominciare dalla prima pagina. Le risposte private non vengono memorizzate su disco. Gli allegati usano richieste separate senza credenziali API.

Le letture e i Mi piace richiedono JSON e accettano anche `application/problem+json`. In caso di errore HTTP nel dettaglio o nelle reazioni, il messaggio include il codice di risposta. Il 429 segnala troppe richieste e il 503 indica indisponibilità temporanea. La verifica del Mi piace esegue soltanto una lettura, anche dopo un errore temporaneo.

La revisione OpenBook `13d74892` aggiunge `postGenerator` facoltativo a `NewPost` e `Post`. Android invia nome ImagoBook, piattaforma Android e versione pubblica se valida e mostra nome e piattaforma dichiarati nel dettaglio. Gli esempi di istanza, creazione, accettazione e stato della pubblicazione provengono da OpenAPI.

## Compatibilità con il contratto di dicembre

La baseline censisce 69 operazioni. L'inventario non implica che ogni operazione abbia una schermata. Nei riferimenti compatti `personStatus=deleted` rimuove identità e navigazione, mentre valori assenti, inattivi o nuovi restano distinti. `commentHidden` conserva la posizione e le risposte senza esporre l'autore o i media. `postCW` è sufficiente anche senza `postCWText`. `mediaUrl` può servire AVIF a piena risoluzione e il formato può differire dall'upload.

Il trasporto autenticato e OAuth imposta `Accept-Language` per ogni richiesta, multipart incluso. Il codice della lingua proviene dalle risorse attive (en, fi, it). Le risposte non richiedono `Content-Language` o `Vary`. Browser e media restano separati.

Il dettaglio legge `postPublishedAt`, `postAttributes.postLocation` e `postAttachments[].mediaExif` senza estrarre GPS dai file. Una sola citazione pubblica o non in elenco con ID diverso può essere aperta tramite GET del post originale. La citazione non partecipa al filtro dei media.

## Interazioni

- `POST /posts/{postId}/comments` invia solo commentContent al primo livello. Il 201 conferma anche senza un commento leggibile. Le creazioni attendono l'ultima pagina e vengono deduplicate.
- `PUT/DELETE /posts/{postId}/announce` usa postDirectAnnounced. Rilancio solo pubblico o non in elenco (201/204), ritiro anche dopo restrizioni (204). Dopo esito incerto occorre rileggere il dettaglio.
- `GET /search?type=profile` dalla seconda lettera e `POST /persons/{personId}/messages` con un riferimento in messageShare e testo facoltativo di massimo 5000 caratteri. Il 201 conferma il salvataggio locale. Il server verifica email e accesso. Nessun reinvio automatico.

## Impostazioni e moderazione

- La scheda Account in Impostazioni riusa `myPerson` di `GET /me` con nome, avatar e handle da `personUsername` e `personDomain`.
- `GET /instance` aggiunge nome, descrizione, icona, contatti e link HTTPS a privacy e regole.
- `GET /me/blocks` segue Link verificati con after uguale all'ultimo ID. Il primo 404, 405 o 501 disabilita i blocchi nella sessione. `GET/PUT/DELETE /persons/{personId}/block` richiede 200 e due booleani coerenti, senza corpo in scrittura.
- `POST /posts/{postId}/reports` e `POST /posts/{postId}/comments/{commentId}/reports` inviano reason e dettagli facoltativi fino a 1000 caratteri. Solo 204 conferma. Esclusi contenuti propri, diretti e oscurati.

## Cancellazione account

`POST /me/delete/code` senza corpo richiede un codice via email (204). La conferma usa lo stesso Bearer e `POST /me/delete` con il solo campo `confirmationCode`, stringa di otto cifre ASCII. Solo 204 conferma. Un 401 chiude la sessione. 403, 409, 422 e 429 distinguono rifiuto, conflitto, codice errato o ultimo amministratore, e limite di frequenza. 404, 405 e 501 disabilitano la funzione per la sessione. In caso di esito incerto verificare sul sito, senza reinviare.
