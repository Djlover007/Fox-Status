# 🦊 Fox Status

Alle Fox-Apps im Blick – mit **Widget für den Startbildschirm**. Design by Mr.Fox.

- Zeigt für jede Fox-App die installierte Version und das neueste Release auf GitHub
- **Widget:** „2 Updates verfügbar“ mit Liste, ⟳ prüft sofort, sonst alle 3 Stunden von selbst
- **Update mit einem Tipp:** lädt die APK aus dem Release und öffnet den Android-Installer (auch „Alle updaten“ nacheinander)
- Nicht installierte Fox-Apps direkt installieren
- Meldung, wenn eine Fox-App ein neues Update bekommt
- Eigene Apps (beliebiges GitHub-Repo mit APK im Release) hinzufügen, Apps abwählen

## So wird verglichen
Die letzte Zahl im Release-Namen (`build-44`, `v44`, `v2.0.44`) gegen den `versionCode` der installierten App.
Fox OBD hat einen festen `versionCode`, dort zählt das Datum des Releases gegen das Installationsdatum.
Die Prüfung nutzt `github.com/<repo>/releases/latest` (kein API-Limit); nur Release-Notizen und APK-Adresse kommen über die GitHub-API.

## Bauen
GitHub Actions (`.github/workflows/build.yml`) baut bei jedem Push die APK und legt sie als Release `build-N` ab.
