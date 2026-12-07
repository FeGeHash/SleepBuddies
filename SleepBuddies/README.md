# SleepBuddies 🌙

Share your sleep with friends. Logins: **robert / robert1** and **ana / ana1** (already friends).

## 1. Put the server online (so both phones can see each other)
The server is `server/server.js` (Node 18+, no dependencies).
- Easiest: create a free account on render.com -> New Web Service -> upload/connect this repo -> Root directory `server`, Start command `node server.js`. You get an address like `https://sleepbuddies.onrender.com`.
- Free hosts may sleep when idle, so the first load can take ~30 seconds. Data resets on free hosts that wipe disk; use a persistent disk if you want history kept.
- Test on your own PC instead: `cd server && node server.js` (address `http://YOUR-PC-IP:3000`, same Wi-Fi).

## 2. Build the APK (no Android Studio needed)
1. Create a GitHub repo and upload this whole folder (keep the `.github` folder).
2. Open the repo's **Actions** tab -> **Build APK** -> wait ~3 minutes.
3. Open the finished run and download **SleepBuddies-apk** -> unzip -> `app-debug.apk`.

Or with Android Studio: open this folder, then Build -> Build APK(s).

## 3. Install and share
Send `app-debug.apk` to your phone and to Ana's (WhatsApp, Drive, etc.), open it, and allow "install unknown apps". In the app, log in and type the **server address** from step 1.

## Changing users or passwords
Edit the two `seedUser(...)` lines in `server/server.js`, then delete `server/data.json` so it re-seeds.
