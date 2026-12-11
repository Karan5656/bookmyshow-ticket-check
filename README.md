# Ticket Watch

Android app that watches a BookMyShow showtimes page and alerts you the moment a chosen cinema starts taking bookings.

1. Open or paste a BookMyShow showtimes link (or share it from the BookMyShow app into Ticket Watch).
2. Type the cinema name as BookMyShow writes it.
3. Tap **Check now** to test, then **Watch every 10 min**.

The phone checks every 10 minutes in the background (a pinned "Watching for tickets" notification shows the last result). When the cinema appears, you get a loud alert; tap it to open the booking page. Watching stops after the alert.

The APK is built by GitHub Actions on every push: Actions tab → latest "Build APK" run → `TicketWatch-apk`.
