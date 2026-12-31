# ZTnet!

App Android nativa per gestire i propri controller [ZTNET](https://github.com/sinamics/ztnet)
e le reti di ZeroTier Central Legacy (my.zerotier.com).
Client non ufficiale, non collegato al progetto ZTNET né a ZeroTier.

## Cosa fa

- Più controller nella stessa app, con email, password e codice 2FA di ZTNET oppure con un
  token API, che può non scadere mai.
- ZeroTier Central Legacy con il token API dell'account. Il nuovo Central non è supportato.
- Si apre solo con impronta o volto; si blocca da sola quando va in secondo piano,
  subito, dopo un po' o mai.
- Reti personali e di organizzazione: crea, rinomina, elimina.
- Membri: autorizza, rinomina, assegna indirizzi IP, rimuove e ripristina.
- Configurazione: rotte, pool IPv4, DNS, rete privata o pubblica.
- Ricerca trascinando giù: reti e organizzazioni di tutti i controller insieme, e i membri
  dentro una rete. Trascinando di più si aggiorna.
- Avvisi, se li attivi, quando un dispositivo nuovo aspetta l'autorizzazione, anche ad app chiusa.
- Due pannelli sui pieghevoli aperti e sui tablet.
- Tema scuro con i colori di ZTNET, chiaro o come il telefono.

Richiede Android 9 o successivo, una biometria di classe 3 e un controller ZTNET
raggiungibile in https. Provata sulle risposte di ZTNET 0.8.8 e 0.8.11.

### Token API di ZTNET

Si crea nella pagina web di ZTNET, impostazioni dell'account, API Access Tokens. Conviene
scegliere entrambi i tipi (Personal e Organization) e Never come scadenza.

L'API di ZTNET fa meno dell'interfaccia web: con il token si gestiscono i membri di tutte le
reti e la configurazione di quelle delle organizzazioni. Per cambiare rotte, indirizzi e DNS
delle reti personali serve l'accesso con email e password.

## Installare

1. Scaricare l'APK dall'ultima [release](https://github.com/tonym961/ZTnet-/releases/latest)
   e aprirlo sul telefono, consentendo l'installazione da quella fonte.
2. Aprire l'app e attivare la protezione con impronta o volto.
3. Aggiungere un controller ZTNET con il suo indirizzo https, lo stesso che si usa nel browser,
   oppure ZeroTier Central con un token creato in Account, API Access Tokens.

Gli APK ufficiali sono firmati con il certificato che ha questa impronta SHA-256:

```
0D:C5:6B:4F:23:82:3E:81:C5:E1:80:C6:33:AF:3C:F3:BF:45:99:6B:1A:A6:2A:98:D1:AC:F0:79:78:35:06:83
```

## Sicurezza

- Password e codici non vengono salvati: resta solo la sessione di ZTNET.
- I token API di ZTNET e di ZeroTier Central valgono senza password né 2FA: si conservano
  cifrati come le sessioni.
- Le sessioni sono cifrate (AES-256-GCM) con una chiave dell'Android Keystore che si usa
  solo dopo la biometria. Se cambiano le impronte registrate, le sessioni si cancellano.
- Gli avvisi sono spenti finché non li attivi. Per controllare ad app chiusa serve una seconda copia
  delle sessioni e dei token, cifrata con una chiave del Keystore che non chiede la biometria. Si
  cancella spegnendo gli avvisi, o se cambiano le impronte registrate.
- Solo https, nessun reindirizzamento verso altri indirizzi, nessun backup nel cloud,
  schermate bloccate.
- Nessuna raccolta di dati: l'app parla con i controller aggiunti e con GitHub, solo per
  cercare aggiornamenti.

## Avvisi

Si attivano in Impostazioni, Notifiche. Non passano da servizi esterni: è il telefono a controllare,
ogni 15 minuti circa, che è il minimo concesso da Android. Senza l'esenzione dal risparmio di
batteria, che l'app propone, i controlli possono ritardare anche di ore.

## Aggiornamenti

L'app legge l'ultima release di questo repository. Per pubblicarne una:

1. cambiare `appVersion` in `app/build.gradle.kts`;
2. compilare l'APK di rilascio;
3. creare una release con etichetta `vX.Y.Z` e l'APK allegato.

L'app installa solo un APK con la stessa firma e una versione più nuova, e solo dopo la
conferma dell'utente.

## Compilare

Serve il JDK 21 e l'Android SDK 35.

```
gradlew testDebugUnitTest
gradlew lintRelease assembleRelease
```

La firma di rilascio si legge da `keystore.properties` (non incluso):

```
storeFile=/percorso/chiave.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Senza quel file la release esce non firmata.

Il carattere è [Inter](https://rsms.me/inter/), ridotto ai caratteri latini, con licenza SIL Open
Font 1.1: il testo è in `app/src/main/assets/licenses/Inter-OFL.txt`.

`tools/mock-ztnet.mjs` è un server ZTNET simulato, con dati inventati, per provare la
versione di debug nell'emulatore.
