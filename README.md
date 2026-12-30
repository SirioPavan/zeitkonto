# Zeitkonto

Bildschirmzeit-Konto für Kinder: Punkte verdienen, Zeit nutzen, Übriges für Ausflüge sparen.

- **Ziel:** Kind sieht jederzeit sein Guthaben, Eltern geben Punkte frei.
- **Regeln:** Gratiszeit und Tagesgrenze einstellbar. 1 Punkt = 1 Minute, nur am selben Tag. Nicht genutzte Punkte wandern um Mitternacht in den Ausflugstopf.
- **Messung:** Die Android-App misst auf dem Kindergerät automatisch und sperrt bei null. Eltern schalten die Automatik ein und aus.
- **Technik:** statische Web-App (GitHub Pages) und Supabase. `schema.sql` enthält die ganze Datenlogik, Zugriff nur über geprüfte Funktionen.
- **Neue Version:** nach Änderungen die Versionsnummer in `sw.js` erhöhen.
