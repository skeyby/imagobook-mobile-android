# Sviluppo Android su Mac con Apple silicon

Configurazione proposta per Kotlin e Jetpack Compose. La preparazione dell’ambiente si può completare prima di creare il progetto Gradle.

## Android Studio

Scaricare [Android Studio stabile per Mac (ARM)](https://developer.android.com/studio), trascinare Android Studio in Applicazioni e completare il Setup Wizard con il profilo Standard. La versione verificata è Rabbit 3, 2026.2.3 Patch 1. Annotare la posizione dell’SDK mostrata dalla procedura. Se si usa il percorso predefinito sarà `~/Library/Android/sdk`.

## SDK Manager

Dalla schermata iniziale scegliere **More Actions → SDK Manager** oppure, a progetto aperto, **Tools → SDK Manager**. Attivare **Show Package Details** per selezionare la versione esatta. Lasciare installate le eventuali versioni aggiuntive scelte dal wizard.

| Scheda | Pacchetto | Selezione |
| --- | --- | --- |
| SDK Platforms | Android SDK Platform | Android 17, API 37.0 (`platforms;android-37.0`) |
| SDK Tools | Android SDK Build-Tools | 36.0.0, predefinita per AGP 9.5 |
| SDK Tools | Android SDK Platform-Tools | Ultima stabile, include `adb` |
| SDK Tools | Android SDK Command-line Tools | latest, include `sdkmanager` e `avdmanager` |
| SDK Tools | Android Emulator | Ultima stabile, per il dispositivo virtuale |

Selezionare **Apply**, controllare i pacchetti e completare la procedura delle licenze. Vedere [SDK Manager](https://developer.android.com/studio/intro/update) e [compatibilità AGP 9.5](https://developer.android.com/build/releases/agp-9-5-0-release-notes). La prima build usa Android Gradle Plugin 9.5.3 con Gradle 9.6.0 tramite [Wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html). Il numero della piattaforma Android e quello dei Build-Tools sono indipendenti.

## Emulatore

Aprire **More Actions → Virtual Device Manager** oppure **Tools → Device Manager**. Creare un dispositivo Phone, ad esempio un Pixel con logo Google Play, e scaricare un’immagine stabile **Android 17 / API 37 / Google Play / arm64-v8a**. Avviarlo e verificare che sia disponibile un browser per OAuth. Basta un dispositivo iniziale. Usando esclusivamente un telefono Android con debug USB autorizzato si possono saltare emulatore e immagine.

Riferimenti per [dispositivi virtuali](https://developer.android.com/studio/run/managing-avds) e [accelerazione su Apple silicon](https://developer.android.com/studio/run/emulator-acceleration).

## Terminale e controlli

Usare il [JDK incluso in Studio](https://developer.android.com/build/jdks) anche per Gradle. Con i percorsi predefiniti questi comandi valgono per la sola sessione corrente di zsh. Se necessario adeguare `ANDROID_HOME` alla posizione indicata da SDK Manager.

```sh
studio="/Applications/Android Studio.app"
if [ -d "$HOME/Applications/Android Studio.app" ]; then
    studio="$HOME/Applications/Android Studio.app"
fi
export JAVA_HOME="$studio/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$PATH"

java -version
sdkmanager --list_installed
adb version
emulator -accel-check
emulator -list-avds
adb devices -l
```

Verificare la presenza dei pacchetti elencati sopra, l’accelerazione disponibile e il nome del dispositivo virtuale. Dopo l’avvio completo, `adb devices -l` deve elencare il dispositivo nello stato `device`. I comandi `emulator` servono solo per un dispositivo virtuale.

Kotlin, Compose e le librerie AndroidX sono configurati nel progetto. Per questa prima fase non occorrono installazioni globali di Gradle, Kotlin o Java, né NDK o CMake. Per la verifica locale eseguire `./gradlew testDebugUnitTest assembleDebug lintDebug`. Il primo avvio richiede accesso alla rete per scaricare Gradle e le dipendenze.
