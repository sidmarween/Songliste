# Songliste

Android-App für die eigene Liste an Lieblingssongs – © marween

- Titel, Interpret, Stilrichtung, Jahr
- Ansichten: Liste, Cover, nur Titel; Suche, Filter nach Stil, Sortierung
- YouTube- und Spotify-Links zum Abspielen
- Cover werden automatisch über die iTunes-Suche geladen
- Import: Facebook-Export (JSON/HTML, YouTube-Titel werden nachgeschlagen), CSV, Text („Interpret - Titel“), Sicherung
- Export: CSV für TuneMyMusic/Soundiiz → Spotify-Playlist, Text teilen, Sicherung (JSON)

Jeder Push auf `main` baut eine APK und legt sie als GitHub-Release ab (für Marv Hub).
Signiert wird mit dem Schlüssel aus den Repo-Secrets `KEYSTORE_B64` und `KS_PASS`; fehlen sie, wird mit einem Debug-Schlüssel signiert.
