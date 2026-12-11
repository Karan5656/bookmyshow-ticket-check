# Ticket Watch

Android app that watches a BookMyShow showtimes page and alerts you the moment a chosen cinema starts taking bookings.

1. Paste a BookMyShow movie link (any city, any movie), or share it from the BookMyShow app into Ticket Watch.
2. Pick the date you want to watch.
3. Optionally type a cinema name; leave it empty to be alerted for any cinema.
4. Tap **Check now** to test, then **Watch every 10 min**.

How it decides: when a date is not on sale yet, BookMyShow quietly shows the nearest date that is, while keeping your date in the URL. So the app reads the page's show data and only alerts when a show is actually dated on your day (and at your cinema, if given).

The phone checks every 10 minutes in the background (a pinned notification shows the last result). When tickets open you get a loud alert; tap it to book. Watching stops after the alert, or once the date has passed.

The APK is built by GitHub Actions on every push and published to the `latest` release: download `TicketWatch.apk` from the Releases page.
