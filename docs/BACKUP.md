# Backup and restore

In QUASAR, open **Settings → Backup**. Pick a folder on your phone or in Google Drive, set a backup password, then tap **Back up now**. If Drive does not offer a folder or cannot finish saving there, pick a phone folder and move the finished copy to Drive.

A finished file ends in **.quasar**. It contains your notes outside the bin, even empty folders, and voice recordings that are still on your phone. Your settings, sign-ins, and speech model stay out of the file. QUASAR locks the file before handing it to Drive, so the contents stay locked during upload and in Drive. A file ending in **.part** is unfinished.

To bring your notes back, choose **Restore**, pick a finished file and enter the password you used when making it. Restore checks the whole file first, keeps your other notes, and skips notes already present. If the same note differs, the backup version can be added as a copy. Old backups stay readable with their original password, even after you change the password in QUASAR.

**If you forget the password, the backup is gone for good.** QUASAR cannot reset it or recover the contents. Keep the password somewhere safe.

Automatic backup runs when you open the app, at most once a day after a successful backup. QUASAR keeps the seven most recent copies it saved from this installation in the chosen folder when the folder lets it delete older ones. Other copies may stay until you remove them.

## File format

A QUASAR 1 backup starts with `QUASAR1\n`, a 16-byte salt, three big-endian 32-bit Argon2id settings (65536 KiB, 3 passes and 4 lanes), and a 32-byte random file nonce. Argon2id version 1.3 makes the master key. HMAC-SHA-256 over the UTF-8 string `quasar backup file` followed by the header derives a key for that file.

AES-256-GCM protects the ZIP data in 64 KiB pieces, each with a 16-byte tag. The full header is checked with each piece. The 12-byte nonce is the final-piece flag as a big-endian 32-bit integer followed by the zero-based piece number as a big-endian 64-bit integer. The final piece can be shorter or empty. Inside the ZIP are Markdown note files, a folder list and WAV recordings.
