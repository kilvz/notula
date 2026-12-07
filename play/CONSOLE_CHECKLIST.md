# Checklist Play Console — Notula (sisi agen sudah selesai, ini bagian manual)

> **Status 2026-12-07 — semua formulir sudah diisi agen via browser Firefox asli (Marionette):**
> Privacy policy, Ads (No), Sign-in details (No), Content rating (ESRB Everyone / PEGI 3),
> Target audience (13-15, 16-17, 18+), Advertising ID (No), Government (No),
> Financial features (none), Health (none), Trader status (Yes/confirmed),
> Foreground service permissions (DataSync: Importing/exporting; MediaProjection:
> Media and content projection; Microphone: Background audio input — masing-masing
> dengan video + deskripsi; alasan "Other" juga diisi agar validasi lolos).
> Harga: **Free** (tersimpan). Internal testing: **Active**, daftar tester
> "Interns" (18 pengguna) terpasang. **Yang tersisa manual:** tekan
> "Send for review" di Publishing overview bila siap naik ke Closed/Production,
> dan jalani closed testing 20 tester/14 hari bila akun personal baru.

Sudah dikerjakan agen (tidak perlu diulang):
- AAB v1.40 (41) terunggah ke track **Internal testing** via API, status completed.
- Listing teks en-US + id terpasang. Ikon 512, feature graphic 1024×500, dan 6 screenshot (1080×2160) terunggah ke listing.
- Privacy Policy live: https://kilvz.github.io/notula/privacy-policy.html
- Tabel Data Safety & instruksi reviewer: `PLAY_STORE.md`.

## 1. Internal testing → Testers (supaya bisa diinstall)
Release management → Testing → Internal testing → **Testers** → tambah email
kamu/penguji → simpan. Bagikan link opt-in-nya ke penguji.

## 2. Data Safety — SELESAI via API (2026-12-07)
Dikirim memakai `applications.dataSafety` dengan CSV `play/data-safety.csv`:
hanya Voice or sound recordings + Other user-generated content (transkrip),
keduanya collected+shared (hanya saat pengguna memilih cloud/terjemahan
online), optional (bisa penuh offline), tujuan App functionality,
encrypted in transit = Ya, deletion mechanism = Ya, account creation = None.
Tidak ada endpoint API untuk Content rating, Target audience, deklarasi
FGS, harga/negara, dan daftar tester — bagian itu tetap manual di Console.
- Data encrypted in transit: **Ya** (semua HTTPS; cleartext hanya localhost).
- Data dapat dihapus pengguna: **Ya** — hapus sesi/riwayat & kosongkan kunci
  di aplikasi, atau uninstall. Sediakan email kontak untuk permintaan hapus.
- Peninjauan keamanan independen: **Tidak**.

| Jenis data | Collected | Shared | Diproses di perangkat | Tujuan | Bisa dihapus |
|---|---|---|---|---|---|
| Audio (rekaman suara) | Ya | Hanya bila pengguna memilih mesin cloud sendiri (BYOK) — dikirim ke penyedia pilihannya | Ya (default lokal) | Fungsionalitas aplikasi | Ya |
| Teks transkrip | Ya | Hanya ke Google Translate bila terjemahan online diaktifkan pengguna | Ya (ML Kit offline tersedia) | Fungsionalitas aplikasi | Ya |
| Berkas audio impor | Ya | Sama seperti audio di atas | Ya | Fungsionalitas aplikasi | Ya |
| API key pengguna | Ya (tersimpan terenkripsi di perangkat) | Tidak (hanya sebagai kredensial ke penyedia pilihan pengguna) | — | Fungsionalitas aplikasi | Ya |
| ID perangkat/iklan, lokasi, pesan, kontak/file | Tidak | — | — | — | — |
| Analitik/crash SDK | Tidak ada | — | — | — | — |

## 3. Content rating & target audiens
- Kuesioner IARC: semua kategori konten **Tidak** (kekerasan/seksual/
  perjudian/narkoba/kata kasar/dll.), interaksi pengguna antar-pengguna
  **Tidak**, berbagi lokasi **Tidak**, pembelian digital **Tidak**.
- Target audiens: **13–17 dan 18+** (Teens and up). Bukan untuk anak di
  bawah 13 tahun. Families program: ikut saja default (tidak perlu ikut).

## 4. Deklarasi lain
- Iklan: **Tidak**, aplikasi ini tidak menampilkan iklan.
- Aplikasi pemerintah: **Tidak**.
- App access: aplikasi **tidak punya login** — ikuti instruksi reviewer di
  `PLAY_STORE.md` (jalur lokal tanpa API key sudah mencakup fungsi inti).

## 5. Deklarasi foreground service (FGS) + video
Untuk tiap tipe, tulis alasan berikut lalu lampirkan video yang sesuai
(berkas di `play/graphics/` di repo, atau dari prarilis `play-v1.40`):

- **microphone** — "User-initiated real-time speech-to-text. The microphone
  foreground service runs only while the user is recording a transcription
  session, with a persistent notification shown for the whole session."
  Video: `fgs-microphone.mp4` (mulai rekam → status Merekam → berhenti).
- **mediaProjection** — "Captures audio from other apps (video, voice notes,
  music) for transcription. Android's system consent dialog is shown on
  every session before capture starts; the service stops when the user
  stops the session."
  Video: `fgs-appaudio.mp4` (pilih mode Suara aplikasi → dialog sistem
  Share entire screen → rekaman berjalan → berhenti).
- **dataSync** — "Downloads speech-recognition models chosen by the user,
  with a progress notification while downloading."
  (Tidak ada klip khusus; unduhan model terlihat dari notifikasi unduhan
  aplikasi. Bila diminta contoh, rekam layar saat mengunduh model Base Q5
  dari Pengaturan → Mesin transkripsi.)

Bukti tambahan bila reviewer meminta: `fgs-notification-shade.png`
(notifikasi FGS “Notula sedang mendengarkan” di notification shade).

## 6. Harga & negara
- Harga: **Gratis**. Negara: semua negara (default) kecuali kamu mau batasi.

## 7. Setelah semua formulir lengkap
Internal testing bisa langsung dibagikan ke tester. Untuk **production**
pada akun personal baru, Google mensyaratkan closed testing 20 tester
selama 14 hari terlebih dulu — jalani itu lewat track Closed testing
setelah internal beres.
