# Copertura REST Android

Il contratto di riferimento è `../openbook/docs/api/openapi.json`. L’inventario completo del server è nella [baseline](api-baseline.json).

| Operazione | Utilizzo |
| --- | --- |
| `POST /oauth/register` | Registra un client pubblico per origine HTTPS. Conserva il client ID dopo il 201, anche alla disconnessione. |
| `/oauth/authorize` | Percorso di autorizzazione definito nello schema OAuth. Browser, scope `api`, codice, state casuale e PKCE S256. |
| `POST /oauth/token` | Scambio del codice o rinnovo in formato form. Il 200 deve contenere un Bearer valido con scadenza. Conserva il refresh token precedente se il rinnovo non ne restituisce uno nuovo. |
| `GET /rest/v1/me` | Identità dal campo `myPerson`. Il menu consente di aggiornare anche se il profilo non è disponibile. |
| `GET /rest/v1/posts` | Timeline personale con `engine=timeline`, `sort=postTimelineAt`, `direction=desc` e `limit=20`. Segue i link verificati e conserva i cursori originali. |

Un 401 sulle letture richiede un nuovo accesso. Un errore `invalid_client` invalida la registrazione locale per l’istanza interessata. Un 422 sulla timeline consente di ricominciare dalla prima pagina. Le risposte private non vengono memorizzate su disco. Gli allegati usano richieste separate senza credenziali API.

Le modifiche OpenBook fino a `740f20ed` aggiungono messaggistica, conversazioni e informazioni nelle notifiche. Non cambiano gli schemi usati dai flussi sopra. Il client Android non invoca le nuove operazioni.
