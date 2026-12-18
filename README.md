# BListen and Transcribe

App Android per ascoltare i vocali di WhatsApp senza che risultino ascoltati, con trascrizione
(sul NAS di casa oppure sul telefono) e cronologia delle trascrizioni salvate.

- Interfaccia Material 3, riproduzione anche a schermo spento, vocale successivo, modalità auricolare
- Nome del mittente letto dalle notifiche di WhatsApp
- Trascrizione con Parakeet 0.6B (sherpa-onnx): sul NAS tramite il server in `server/`, oppure sul telefono
  (il motore e il modello si scaricano solo se si sceglie «Telefono»)
- Cronologia: le trascrizioni restano salvate sul telefono, in un unico file compresso

## Installare e aggiornare con Obtainium

1. In Obtainium: **Aggiungi app** → incolla l'indirizzo di questa repository.
2. Scegli l'APK `BListenAndTranscribe-<versione>.apk` della release più recente.

## Compilare

Servono JDK 17, Android SDK e Gradle 8.14.

```sh
sh scarica-librerie.sh          # scarica sherpa-onnx e prepara la versione leggera
gradle :app:assembleRelease     # APK in app/build/outputs/apk/release/
```

Per firmare l'APK servono `listen.jks` nella cartella principale e la variabile `LISTEN_KEY_PASSWORD`.
Senza, la compilazione usa la chiave di debug.

## Pubblicare una versione

Aumenta `versionCode` e `versionName` in `app/build.gradle.kts` e carica su `main`. Se la release `v<versionName>` non esiste, GitHub Actions compila, firma e la pubblica con l'APK, senza creare tag a mano (servono i segreti `KEYSTORE_B64` e `KEY_PASSWORD`).

## Server per il NAS

Vedi `server/LEGGIMI.md`.

## Licenza

GNU General Public License v3.0 o successiva (vedi `LICENSE`). Il programma è libero, senza pubblicità né pagamenti:
chi lo modifica e lo distribuisce deve mantenere gli stessi diritti per gli utenti.
