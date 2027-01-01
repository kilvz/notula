<!-- v1.58 privacy and release changes are summarized below. -->
# Notula — suara jadi teks, langsung

[English](README.md) | **Bahasa Indonesia**

[![GitHub stars](https://img.shields.io/github/stars/kilvz/notula?style=flat)](https://github.com/kilvz/notula/stargazers)
[![Latest release](https://img.shields.io/github/v/release/kilvz/notula?style=flat)](https://github.com/kilvz/notula/releases)

Aplikasi Android (Kotlin + Jetpack Compose) yang menampilkan ucapan sebagai teks secara langsung, dari mikrofon maupun audio aplikasi lain (video, voice note, musik), dengan mesin transkripsi lokal **atau** API premium. Sangat membantu juga bagi pengguna Tuli dan kurang dengar untuk mengikuti percakapan, panggilan lewat speaker, kelas, rapat, dan video.

## Unduh

- **Google Play:** https://play.google.com/store/apps/details?id=id.notula.app
- **APK langsung:** build publik terbaru dari [GitHub Releases](https://github.com/kilvz/notula/releases)

Gratis, tanpa akun. Versi Play Store diperbarui lewat Google Play; APK GitHub diperbarui dari GitHub Releases.

## Isu & permintaan fitur

Menemukan bug atau punya ide (terutama peningkatan aksesibilitas)? Silakan buka issue — template akan memandumu:
- [Laporan bug](https://github.com/kilvz/notula/issues/new?template=bug_report.md)
- [Permintaan fitur](https://github.com/kilvz/notula/issues/new?template=feature_request.md)

Jangan sertakan API key atau data pribadi dalam laporan.

## Fitur

- **Tiga sumber audio**
  - Mikrofon (termasuk panggilan dengan speaker).
  - Suara aplikasi lain lewat `AudioPlaybackCapture` (Android 10+).
  - Mikrofon + aplikasi sekaligus, setiap baris diberi label sumbernya.
- **Wizard pertama kali jalan** — penyiapan 8 langkah (dimulai dari bahasa yang diucapkan) untuk mengatur bahasa output/terjemahan, mesin, penyimpanan model, sumber audio, izin, dan tampilan sebelum pertama kali dipakai.
- **Penyaringan per aplikasi** — hanya transkrip audio dari aplikasi yang dipilih (menggunakan filter UID Android untuk mengetahui aplikasi terdepan). Daftar berisi **semua aplikasi terpasang** dan bisa dicari.
- **Caption mengambang (overlay)** — gelembung + panel caption di atas film/video/aplikasi lain.
  - Mengaktifkan overlay **langsung mulai merekam**.
  - Tombol **REC/STOP di panel overlay** (dan tekan-lama gelembung) untuk mulai/berhenti tanpa membuka Notula.
  - Otomatis tampil saat pindah dari Notula ke aplikasi lain; otomatis sembunyi saat Notula dibuka.
  - **Ukuran panel bisa di-resize** dengan menarik sudut kanan-bawah (◢); ukuran disimpan.
  - **Kontrol langsung di overlay**: tombol **A− / A+** (kecil-besar huruf), **Aa** (ganti font berikutnya), dan **STOP/REC**.
  - **Warna teks & warna latar panel** bisa dipilih, plus kepekatan latar, jumlah baris, rata teks, dan posisi geser.
- **Mesin transkripsi**
  - Lokal/offline: Whisper via whisper.cpp (99 bahasa). Pilihan: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, terbaik)**, Turbo FP16; bisa impor `.bin` sendiri.
  - **Qwen3-ASR 0.6B (eksperimental)** lewat sherpa-onnx: 30+ bahasa termasuk Indonesia, decoder 0,6B int8 (±940 MB, arm64, RAM ≥6 GB). Lebih berat dan lambat daripada model Whisper kecil; Notula belum mempublikasikan benchmark WER Indonesia khusus HP untuk paket ini. Ditandai **Eksperimental** di UI; unduhan manual, bukan bagian dari auto-tune.
  - **Rekomendasi perangkat**: memilih model dari RAM/SoC/performa tanpa uji kecepatan yang lama.
  - Android on-device (`SpeechRecognizer`) — khusus mic, Android 12+ dengan layanan pengenalan offline yang tersedia.
  - API cloud dengan **kunci Anda sendiri**: Groq, **Gemini 3 Flash** (kuota gratis terbatas), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, dan endpoint OpenAI-compatible apa pun.
  - **Pemilih model otomatis**: setelah API key ditempel, daftar model diambil langsung dari penyedia (dengan label Gratis/Rekomendasi) — tidak perlu mengetik manual.
- **Deteksi bunyi (on-device)** — peristiwa bunyi dari YAMNet (hujan, bel pintu, tepuk tangan, gonggongan anjing, …) tampil di transkrip sebagai penanda bunyi kecil dengan timing, bukan sebagai kata yang membingungkan. Bisa dimatikan, lengkap dengan slider sensitivitas.
- **Pengenalan pembicara (opsional)** — Notula memberi label suara Pria/Wanita dari pitch, mengelompokkan pembicara tak dikenal (Pria 1, Wanita 2, …), dan bisa memberi nama pada suara yang berulang; profil bernama dikenali pada sesi berikutnya. Embedding disimpan terenkripsi di perangkat.
- **Bahasa aplikasi (output)** — transkrip bisa diterjemahkan ke bahasa tampilan (Indonesia/English/Melayu). Terjemahan default memakai ML Kit on-device (model bahasa perlu diunduh sekali). Pilihan Google atau Otomatis mengirim teks ke Google Translate setelah dipilih pengguna. Teks non-Latin (Cina, Rusia, Arab, Thailand) otomatis diubah ke huruf Latin.
- **Impor file audio** (wav/mp3/m4a/ogg/opus) untuk voice note yang tidak bisa ditangkap langsung.
- **Tipografi transkrip**: 14 pilihan huruf (Inter, Poppins, Plus Jakarta, Space Grotesk, Lexend, Rubik, Nunito, Quicksand, JetBrains Mono, Lora, Merriweather, Playfair, Caveat + sistem) dengan pengatur ukuran, ketebalan, jarak huruf, dan tinggi baris.
- Riwayat sesi otomatis, salin/bagikan, mode gelap edge-to-edge, animasi waveform, dan notifikasi foreground service.
- Template overlay bisa diakses dari chip **Overlay** di layar Transkrip atau bagian *Caption mengambang* di Pengaturan.

## Cara pakai singkat

1. Pada peluncuran pertama, selesaikan **wizard** (dimulai dari bahasa yang diucapkan), atau buka **Atur → Mesin transkripsi** dan pilih mesin.
   - **Lokal**: unduh model (Base ±142 MB) sekali, lalu transkripsi jalan tanpa internet.
   - **API**: tempel API key, model bisa diubah.
2. Pilih mode sumber di layar Transkrip: **Mikrofon / Suara aplikasi / Mic + aplikasi**.
3. Untuk audio aplikasi, Android akan menampilkan dialog izin "rekam atau siarkan" — setujui.
4. Untuk membatasi aplikasi tertentu: aktifkan **Filter aplikasi** dan pilih aplikasinya (filter UID aplikasi; tidak membutuhkan izin Aksesibilitas).
5. Tekan tombol mic untuk mulai/berhenti. Transkrip tersimpan otomatis di **Riwayat**.

## Fallback otomatis

Saat merekam, Notula memilih mesin yang benar-benar tersedia:

1. **Mesin pilihan** (mis. mesin cloud) jika internet ada.
2. **Whisper lokal** jika internet mati/tidak stabil dan model lokal sudah ada.
3. **Android on-device** (khusus mode mikrofon pada perangkat yang mendukung) jika model lokal belum ada.

Fallback ditampilkan sebagai banner **“Mode fallback”** di layar Transkrip dan tetap terlihat selama sesi. Mode sumber default adalah **Mikrofon**; untuk mode audio aplikasi, fallback ke Android tidak dipakai karena Android hanya bisa mengenali mikrofon.

## Rekomendasi mesin (per Desember 2026)

| Kebutuhan | Pilihan |
| --- | --- |
| Gratis & cepat | **Groq** `whisper-large-v3-turbo` (API key Anda sendiri, kuota gratis) — 20 req/menit, 2.000/hari, 8 jam audio/hari |
| Gratis, paham konteks | **Gemini 3 Flash** (`gemini-3-flash-preview`) — kuota harian gratis |
| Akurasi tertinggi | **ElevenLabs Scribe v3** (`scribe_v3`) atau **OpenAI** `gpt-transcribe` |
| Opsi lokal eksperimental | **Qwen3-ASR 0.6B** (eksperimental, ±940 MB, arm64 + RAM ≥6 GB) — lebih lambat/berat, belum diuji benchmark di HP |
| Offline/privasi | **Whisper large-v3-turbo Q5** (574 MB) di HP kencang; Small Q5 (190 MB) untuk HP menengah |
| Tanpa unduh | **Android on-device** (khusus mikrofon) |

## Model lokal otomatis

Saat pertama dibuka di jaringan tak terbatas (Wi-Fi), Notula memilih model berdasarkan **profil perangkat**, bukan menebak:

- **RAM** total, **jumlah inti CPU**, **frekuensi maksimum** (`cpufreq`), **nama SoC** (`Build.SOC_MODEL`), **Media Performance Class** (Android 12+), dan dukungan instruksi **dot-product/i8mm** (ARM64).
- Skor 0–100 → kelas Rendah/Cukup/Menengah/Tinggi → model awal Tiny / Base Q5 / Small Q5 / Turbo Q5.
- Model awal itu **diunduh lalu diuji kecepatannya** (±6 detik audio, dua kali inferensi). Jika satu potongan butuh lebih dari 7 detik, aplikasi otomatis **turun ke model di bawahnya**, menguji lagi, dan hanya menyisakan model terpilih.
- Hasilnya bisa dilihat di **Pengaturan → Model lokal** (profil perangkat, skor, model terpilih) dan diulang lewat **Uji kecepatan & pilih otomatis**.

Bisa dimatikan di sakelar **Unduh otomatis model terbaik**.

## Lokasi penyimpanan model (tahan update)

- Jika pengguna memberi izin **All files access**, model disimpan di **`/sdcard/Notula/models`** (publik).
  Folder ini **tidak ikut terhapus** saat aplikasi di-update **maupun di-uninstall**, jadi tidak perlu mengunduh ulang.
- Tanpa izin tersebut, model disimpan di penyimpanan internal app (hilang bila data aplikasi dihapus).
- Lokasi lama tetap dideteksi; ada tombol **Izinkan** di kartu Lokal dan migrasi otomatis ke folder publik setelah izin diberikan.

## Unduhan model di latar belakang

- Unduhan Whisper/Qwen berjalan di **foreground service bertipe `dataSync`** dengan **notifikasi progres** (persen, MB, nama berkas, tombol Batal). Pindah aplikasi atau kunci layar tidak menghentikan unduhan.
- Unduhan memakai **HTTP Range** sehingga bisa dilanjutkan (`Lanjutkan`) setelah jaringan terputus; berkas `.part` disimpan.
- Setiap berkas diverifikasi **SHA-256** terhadap checksum resmi setelah selesai. Jika tidak cocok, berkas dihapus dan status menjadi “Checksum tidak cocok — unduh ulang”.
- Tombol **Periksa checksum model** memverifikasi ulang semua model terpasang (Whisper + Qwen).
- Pengecekan ruang penyimpanan sebelum mengunduh.

## Perlindungan model lokal (anti-hang)

- Sebelum memakai model lokal, aplikasi mengecek **RAM tersedia** (bobot model × 1,6 + 450 MB). Model yang tidak muat otomatis dilewati dan dipilih model terpasang terbaik yang muat.
- Berkas model divalidasi terhadap **ukuran resmi dan SHA-256**; unduhan terpotong ditolak sebelum dimuat (mencegah native abort/aplikasi tertutup).
- Inferensi memakai maksimal **2–3 thread** dengan prioritas latar, dan potongan 1–2 detik **digabung** menjadi 4–12 detik agar CPU tidak dipanggil berulang untuk jendela 30 detik.
- Jika RAM menipis saat merekam, sesi dihentikan dengan pesan yang jelas, bukan crash.

## Batasan sistem Android (penting)

- Rekaman audio aplikasi lain memerlukan **Android 10+** dan izin tangkapan layar. Ini adalah API resmi Android; tanpa root tidak ada cara lain.
- Aplikasi sumber **boleh menolak** dibagikan audionya (`allowAudioPlaybackCapture=false`). WhatsApp dan sebagian pemutar DRM melakukannya. Solusinya: ekspor/simpan voice note sebagai file, lalu pakai **File → impor audio**.
- **Panggilan suara** tidak dapat direkam langsung oleh aplikasi pihak ketiga. Gunakan mode **Mikrofon** dengan pengeras suara.
- Transkripsi lokal berjalan di perangkat: kecepatan ±1–3× realtime tergantung CPU HP. Mode API lebih cepat dan lebih akurat untuk bahasa campuran.
- Mode API mengirim potongan audio ke penyedia yang dipilih. Mode pengenalan lokal tidak mengirim audio. Terjemahan Google/Otomatis mengirim teks bila dipilih pengguna.

## Build

Prasyarat: JDK 17, Android SDK Platform 37.2, Build Tools 37.0.0, NDK 27.3, CMake 3.22.1.

```bash
./gradlew :app:assembleGithubDebug -Pabi=arm64-v8a          # APK debug
./gradlew :app:assembleGithubRelease -Pabi=arm64-v8a        # APK release bertanda tangan
```

Konfigurasi tanda tangan dibaca dari `keystore.properties` lokal opsional
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) — jangan pernah commit keystore (`*.jks` di-gitignore). Rilis bertag memerlukan secret `CI_KEYSTORE_B64`, `CI_KEYSTORE_PASSWORD`, `CI_KEY_PASSWORD`, dan `CI_KEY_ALIAS`; gunakan identitas penandatanganan lama.

APK hasil build: `app/build/outputs/apk/github/release/`.

## Struktur

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  java/id/notula/app/
    core/                  model, preferensi, bus state, penyimpanan sesi
    service/               foreground service perekaman & transkripsi
    stt/                   mesin STT (Whisper lokal, API, VAD, decoder file)
    ui/                    Compose: Live, Riwayat, Pengaturan, sheet
    util/                  WAV, resampler, format waktu
```

## ⭐ Beri bintang di repo ini

Jika Notula membantu Anda — mengikuti percakapan, panggilan, kelas, atau video lewat caption langsung — silakan beri ⭐ [bintang di GitHub](https://github.com/kilvz/notula/stargazers). Tidak berbayar, membantu orang lain menemukan proyek ini, dan menyemangati pengembangan berkelanjutan. Terima kasih!

## Lisensi komponen

- whisper.cpp — MIT.
- sherpa-onnx — Apache-2.0.
- ONNX Runtime — MIT (termasuk ThirdPartyNotices).
- Google ML Kit — Google APIs Terms of Service.
- TensorFlow Lite / LiteRT dan YAMNet (deteksi bunyi) — Apache-2.0.
- Fonta Google Fonts — SIL Open Font License 1.1.
- Kode aplikasi ini dibuat khusus untuk proyek Notula.
- Teks lisensi gabungan disertakan di aplikasi (`app/src/main/assets/third_party_notices.txt`) dan ditampilkan di Atur → Tentang → Lisensi komponen.
- Library native: whisper.cpp disertakan dari sumber di `app/src/main/cpp/whisper.cpp` (subset v1.7.6 / a8d002c); sherpa-onnx v2.0.3 dan ONNX Runtime v1.28.2 disertakan sebagai binary siap pakai di `app/src/main/jniLibs/` (lihat `docs/native-provenance.md`).

## Perubahan keamanan v1.58

- ML Kit offline adalah default; Google/Otomatis hanya setelah pilihan pengguna. Saat upgrade dari versi lama, pilihan terjemahan dan pencocokan pembicara yang tersimpan direset sekali ke ML Kit/off; pengguna bisa memilih lagi secara sengaja dan pilihan baru itu bertahan.
- Filter audio berdasarkan UID, tanpa layanan Aksesibilitas. Daftar kosong menghentikan capture aplikasi; paket yang berbagi UID terekam bersama.
- Server kustom wajib HTTPS; API key dan embedding suara dienkripsi dengan Android Keystore. Berkas model kustom yang diimpor adalah tepercaya pengguna dan tidak diverifikasi katalog.
- Riwayat disimpan secara transaksional dengan checkpoint SQLite; JSON lama diimpor secara atomik dan berkas lama yang rusak dipertahankan tanpa menghalangi penyimpanan baru. Sesi yang sedang aktif bersifat baca-saja sampai penyimpanan akhir. Hapus semua riwayat mencatat keputusan discard dalam transaksi yang sama dengan penghapusan SQLite dan melaporkan kegagalan pembersihan berkas lama secara jujur.
- Backup cloud dinonaktifkan dan aturan pengecualian backup/transfer dideklarasikan; sebagian alat migrasi OEM tetap mungkin menyalin data aplikasi.
- Build Play menggunakan penyimpanan privat dan tidak meminta akses semua berkas/aplikasi. Build GitHub tetap menyediakan penyimpanan model publik opsional.
- Checklist uji dan rilis: [hardening-validation.md](docs/hardening-validation.md).
