# ImagoBook per Android

## Perimetro confermato

Sviluppiamo un client nativo Android di ImagoBook. Il riferimento funzionale e visivo è ImagoBook Mobile iOS. L'intero progetto iOS è in sola lettura. Il contratto REST è quello di OpenBook. La tabella descrive il riferimento iOS. Il [README](../README.md) riporta le funzionalità già disponibili su Android.

## Comportamenti da conservare

| Area | Comportamento di riferimento |
| --- | --- |
| Accesso | Scelta dell’istanza, registrazione pubblica per istanza, OAuth con PKCE nel browser, rinnovo della sessione e disconnessione locale. Logo ImagoBook completo. |
| Home | Firma Imago a scomparsa e avatar dell'account sempre disponibile. Timeline personale con `engine=timeline`. Filtrare ogni pagina per allegati immagine o video e proseguire anche quando una pagina non vuota contiene solo testo. |
| Media | Foto a larghezza piena, proporzioni reali, caroselli misti in ordine originale. Un solo video attivo, inizialmente muto. Contenuti sensibili coperti anche quando escono dallo schermo. |
| Post | Autore originale in sovrimpressione. Doppio tocco per il Mi piace, stato confermato dal server e condiviso tra le schermate. La linguetta apre il dettaglio con didascalia completa e commenti paginati in sola lettura. Tornando indietro si conservano posizione e allegato. |
| Profili e hashtag | Avatar, handle e biografia. Gallerie con gli stessi componenti della Home. Menzioni complete e hashtag navigabili, condivisione di sistema, follow e conferma della revoca. |
| Pubblicazione | Una foto o un video dalla fotocamera o dalla libreria. Testo, descrizione alternativa, pubblico e posizione facoltativa disattivata inizialmente. Per HEIC/HEIF creare automaticamente una copia JPEG, conservare l’originale e avvisare solo in caso di errore. Distinguere pubblicazione confermata, elaborazione video e risultato incerto. |

La specifica OpenBook aggiornata in `26dbdc8d` chiarisce che la timeline può includere post e rilanci già visibili di profili con richiesta di follow in attesa. I contenuti riservati ai follower richiedono l’approvazione. Non scartare elementi della timeline in base allo stato del follow.

## Prima tappa Android

Usare Kotlin e Jetpack Compose. Partire da accesso, ripristino della sessione e Home fotografica con caroselli, avvisi sui contenuti e paginazione. Verificare su emulatore il ritorno dal browser e il ripristino dopo la ricreazione dell'Activity. Riprendere dai test Swift gli scenari di sessione scaduta, continuazione ripetuta, pagina senza media e risposte tardive dopo la disconnessione.

La prima build usa `it.brancatelli.imagobook.android`, callback `it.brancatelli.imagobook.android://oauth/callback` e Android 10 (API 29) come minimo. Il livello SDK installato per compilare non fissa la versione minima supportata. Le priorità successive restano da concordare.

## Differenze ancora aperte rispetto a iOS

Le due guide di copertura riportano le stesse 21 combinazioni di metodo e percorso, contando separatamente lettura, creazione e rimozione dei follow. La pagina OAuth di autorizzazione è comune ed è conteggiata a parte. Restano differenze nel comportamento dei client.

| Area | Cosa resta da allineare su Android |
| --- | --- |
| Fotocamera | iOS apre direttamente il mirino con accesso alla libreria, selezione foto/video, zoom con gesto e pulsanti e messa a fuoco al tocco sui dispositivi compatibili. Android delega scatto e registrazione alla fotocamera di sistema. |
| Account | Aggiungere il dominio dell’istanza, distinguere caricamento ed errore di `/me` e consentire di riprovare il solo caricamento dell’account. Su iOS il menu permette di aggiornare la Home anche dalle schermate interne. |
| Profili | Separare gli errori e i tentativi di ricarica del profilo da quelli del feed. Distinguere le richieste soggette ad approvazione, disabilitare le nuove richieste verso profili sospesi o inattivi e consentire di aggiornare il solo stato del follow dal menu del pulsante. |
| Lettura | Risolvere i collegamenti Markdown relativi sulla base degli URI di post, profilo e commento. Distinguere le istanze senza supporto per i commenti dagli errori temporanei e ricontrollare il post in caso di 404 sui commenti. |
| CW | Su Android 10 e 11 il contenuto è coperto da uno sfondo opaco. La miniatura sfocata è disponibile da Android 12. |

Scrittura e modifica dei commenti, creazione di caroselli, ricerca generale e notifiche sono rimandate anche nel riferimento iOS.

## Riferimenti iOS in sola lettura

In `../imagobook-mobile-ios/` consultare il README per le funzioni correnti, `docs/API_COVERAGE.md` per l’uso delle operazioni, `docs/ARCHITECTURE.md` per le transizioni di stato e `Tests/OpenBookCoreTests/` per i casi limite. Le prove grafiche restano in `analysis/logo_design/`. Qui conserviamo solo i [vettori finali](../design/brand).
