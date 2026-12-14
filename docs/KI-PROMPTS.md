# Verwendete KI-Prompts

**Werkzeug:** Claude (Anthropic), Modell Claude Opus 5.5, in der Claude-Desktop-App (Claude Code), 14.12.2026.
Die KI hatte Zugriff auf den Moodle-Kurs (eingeloggter Browser), das GK7.1-Projekt auf dem PC und GitHub.

## Prompts (sinngemäß zusammengefasst)

Die Übung ist in **einer** Sitzung entstanden. Diese Anweisungen habe ich der KI gegeben:

1. **Zugang zum Kurs:** Frage, ob die KI Übungen im E-Learning-Kurs ansehen kann. Danach Link zur Kursübersicht
   und Anmeldung im Browser.
2. **Hauptauftrag:** Die Übung „MidEng GK7.2 gRPC Framework (Grundlagen)“ im Kurs SYT Labor vollständig umsetzen,
   im Stil eines Schülers, der recht gut programmieren kann:
   - alle angegebenen Quellen und Dokumente ansehen
   - Java verwenden, wo nichts anderes vorgegeben ist
   - die EK-Teile (Erweiterte Kompetenzen) weglassen
   - das verlangte GitHub-Repository anlegen und den Code auf meinem PC speichern
   - am Ende erklären, was abzugeben ist und wie man das Programm startet und vorführt
3. **Repository:** den Code in einzelnen, aufeinander aufbauenden Commits ins Repository hochladen.

## Was die KI damit gemacht hat

- Aufgabenstellung, HelloWorld-Repository und Folien gelesen
- das GK7.1-Projekt kopiert und um den gRPC-Teil erweitert: `.proto`, Service, Streaming, Mapper, Interceptor,
  Tests, Python-Client
- gebaut, getestet (Gradle-Tests und echte Client-Aufrufe gegen den laufenden Server) und die Konsolen-Ausgaben
  aufgezeichnet
- README, Cheatsheet, Protokoll und diese Datei geschrieben, das GitHub-Repository angelegt
