# Notula — suara jadi teks, langsung

[English](README.md) | **Bahasa Indonesia**

[![GitHub stars](https://img.shields.io/github/stars/kilvz/notula?style=flat)](https://github.com/kilvz/notula/stargazers)
[![Latest release](https://img.shields.io/github/v/release/kilvz/notula?style=flat)](https://github.com/kilvz/notula/releases)

Aplikasi Android (Kotlin + Jetpack Compose) yang menampilkan ucapan sebagai teks secara langsung, dari mikrofon maupun audio aplikasi lain (video, voice note, musik), dengan mesin transkripsi lokal **atau** API cloud. Sangat membantu juga bagi pengguna Tuli dan kurang dengar untuk mengikuti percakapan, panggilan lewat speaker, kelas, rapat, dan video.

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
- **Penyaringan per aplikasi** — hanya transkrip audio dari aplikasi yang dipilih. Deteksi aplikasi terdepan memakai **Akses penggunaan** (Usage Access yang kamu berikan di Pengaturan sistem; tanpa Accessibility Service dan tanpa membaca konten layar). Pemilih menampilkan aplikasi yang bisa diluncurkan lewat `<queries>` terbatas (build non-Play juga meminta aplikasi terpasang bila visibilitas paket Android mengizinkan) dan bisa dicari.
- **Caption mengambang (overlay)** — gelembung + panel caption di atas film/video/aplikasi lain.
  - Mengaktifkan overlay dari layar Transkrip **langsung mulai merekam** (mengaktifkan dari Pengaturan hanya menampilkan overlay).
  - Tombol **REC/STOP di panel overlay** (dan tekan-lama gelembung) untuk mulai/berhenti tanpa membuka Notula.
  - Otomatis tampil saat pindah dari Notula ke aplikasi lain; otomatis sembunyi saat Notula dibuka.
  - **Ukuran panel bisa di-resize** dengan menarik sudut kanan-bawah (◢); ukuran disimpan.
  - **Kontrol langsung di overlay**: tombol **A− / A+** (kecil-besar huruf), **Aa** (ganti font berikutnya), dan **STOP/REC**.
  - **Warna teks & warna latar panel** bisa dipilih, plus kepekatan latar, jumlah baris, rata teks, dan posisi geser.
- **Mesin transkripsi**
  - Lokal/offline: Whisper via whisper.cpp (99 bahasa). Pilihan: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, terbaik)**, Turbo FP16; bisa impor `.bin` sendiri.
  - **Qwen3-ASR 0.6B (eksperimental)** lewat sherpa-onnx: 30+ bahasa termasuk Indonesia, decoder 0,6B int8 (±940 MB, arm64, RAM ≥6 GB). Benchmark 2026 menunjukkan WER Indonesia ±5,0% vs Whisper large-v3-turbo ±8,8%, tetapi lebih lambat dan berat. Ditandai **Eksperimental** di UI; unduhan manual, bukan bagian dari auto-tune.
  - **Rekomendasi perangkat**: memilih model awal dari RAM/SoC/kelas performa perangkat — tanpa benchmark sintetis yang lama.
  - Android on-device (`SpeechRecognizer`) — instan, gratis, khusus mic; memakai pengenal on-device offline perangkat (hanya perangkat Android 12+ yang mendukung).
  - API cloud dengan **kunci Anda sendiri**: Groq, **Gemini 3 Flash** (kuota gratis terbatas), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, dan endpoint OpenAI-compatible apa pun (wajib HTTPS; localhost/127.0.0.1/::1 boleh HTTP).
  - **Pemilih model otomatis**: setelah API key ditempel, daftar model diambil langsung dari penyedia (dengan label Gratis/Rekomendasi) — tidak perlu mengetik manual.
- **Deteksi bunyi (on-device)** — peristiwa bunyi dari YAMNet (hujan, bel pintu, tepuk tangan, gonggongan anjing, …) tampil di transkrip sebagai penanda bunyi kecil dengan timing, bukan sebagai kata yang membingungkan. Bisa dimatikan, lengkap dengan slider sensitivitas.
- **Pengurang derau / isolasi suara (eksperimental, opsional)** — model on-device GTCRN, DPDFNet, atau VoxLock dapat membersihkan ucapan sebelum pengenalan; unduhan terverifikasi dan bisa dibatalkan aman.
- **Sensitivitas mikrofon (50–300%)** dan penyaring halusinasi ucapan (mis. kata "system" liar saat hening/derau).
- **Pengenalan pembicara** — Notula memberi label suara Pria/Wanita dari pitch, mengelompokkan pembicara tak dikenal (Pria 1, Wanita 2, …), dan bisa memberi nama pada suara yang berulang; profil bernama dikenali pada sesi berikutnya. Embedding tersimpan di perangkat.
- **Bahasa output (terjemahan)** — Indonesia/English/Melayu, terpisah dari bahasa tampilan aplikasi (Indonesia/English). Transkrip bisa diterjemahkan dengan **Model lokal (ML Kit)** sepenuhnya on-device (model bahasa diunduh sekali lewat jaringan unmetered/tak terbatas, seperti Wi-Fi) atau **Google (online)** (teks transkrip, bukan audio, dikirim ke Google Translate; fallback ke ML Kit lokal). Jika Selalu terjemahkan mati, hanya teks non-Latin (Cina, Rusia, Arab, Thailand) yang diterjemahkan ke huruf Latin bahasa output. Jika memilih mesin cloud Gemini opsional, Gemini menerjemahkan di dalam permintaan cloud yang sama saat terjemahan aktif.
- **Impor file audio** (wav/mp3/m4a/ogg/opus) untuk voice note yang tidak bisa ditangkap langsung.
- **Tipografi transkrip**: 14 pilihan huruf (Inter, Poppins, Plus Jakarta, Space Grotesk, Lexend, Rubik, Nunito, Quicksand, JetBrains Mono, Lora, Merriweather, Playfair, Caveat + sistem) dengan pengatur ukuran, ketebalan, jarak huruf, dan tinggi baris.
- Riwayat sesi otomatis, salin/bagikan, mode gelap edge-to-edge, animasi waveform, dan notifikasi foreground service.
- Template overlay bisa diakses dari chip **Overlay** di layar Transkrip atau bagian *Caption mengambang* di Pengaturan.

## Cara pakai singkat

1. Pada peluncuran pertama, selesaikan **wizard** (dimulai dari bahasa yang diucapkan), atau buka **Pengaturan → Mesin transkripsi** dan pilih mesin.
   - **Lokal**: unduh model (Base ±142 MB) sekali, lalu transkripsi jalan tanpa internet.
   - **API**: tempel API key, model bisa diubah.
2. Pilih mode sumber di layar Transkrip: **Mikrofon / Suara aplikasi / Mic + aplikasi**.
3. Untuk audio aplikasi, Android akan menampilkan dialog izin "rekam atau siarkan" — setujui.
4. Untuk membatasi aplikasi tertentu: aktifkan **Batasi ke aplikasi tertentu** dan pilih aplikasinya (butuh **Akses penggunaan**, diberikan lewat tombol di aplikasi yang membuka Pengaturan sistem).
5. Tekan tombol mic untuk mulai/berhenti. Transkrip tersimpan otomatis di **Riwayat**.

## Fallback otomatis

Saat merekam, Notula memilih mesin yang benar-benar tersedia:

1. **Mesin pilihan** (mis. mesin cloud) jika internet ada.
2. **Whisper lokal** jika internet mati/tidak stabil dan model lokal sudah ada.
3. **Android bawaan on-device** (khusus mode mikrofon) jika pengenal suara on-device tersedia dan model lokal belum ada.

Fallback ditampilkan sebagai banner **“Mode fallback”** di layar Transkrip dan tetap terlihat selama sesi. Mode sumber default adalah **Mikrofon**; untuk mode audio aplikasi, fallback ke Android tidak dipakai karena Android hanya bisa mengenali mikrofon.

## Rekomendasi mesin (per Desember 2026)

| Kebutuhan | Pilihan |
| --- | --- |
| Gratis & cepat | **Groq** `whisper-large-v3-turbo` (API key Anda sendiri, kuota gratis) — 20 req/menit, 2.000/hari, 8 jam audio/hari |
| Gratis, paham konteks | **Gemini 3 Flash** (`gemini-3-flash-preview`) — kuota harian gratis |
| Akurasi tertinggi | **ElevenLabs Scribe v3** (`scribe_v3`) atau **OpenAI** `gpt-transcribe` |
| Akurasi lokal terbaik | **Qwen3-ASR 0.6B** (eksperimental, ±940 MB, arm64 + RAM ≥6 GB) — WER Indonesia ±5,0% |
| Offline/privasi | **Whisper large-v3-turbo Q5** (574 MB) di HP kencang; Small Q5 (190 MB) untuk HP menengah |
| Tanpa unduh | **Android on-device** (khusus mikrofon; butuh pengenal suara on-device offline perangkat, Android 12+) |

## Model lokal otomatis

Saat pertama dibuka di jaringan tak terbatas (Wi-Fi), Notula memilih model berdasarkan **profil perangkat**, bukan menebak:

- **RAM** total, **jumlah inti CPU**, **frekuensi maksimum** (`cpufreq`), **nama SoC** (`Build.SOC_MODEL`), **Media Performance Class** (Android 12+), dan dukungan instruksi **dot-product/i8mm** (ARM64).
- Skor 0–100 → kelas Rendah/Cukup/Menengah/Tinggi → model awal Tiny / Base Q5 / Small Q5 / Turbo Q5.
- Model awal yang direkomendasikan profil perangkat itu diunduh otomatis bila **Unduh otomatis model terbaik** aktif (unduhan otomatis pertama memakai jaringan tak terbatas).
- Profil perangkat dan pilihan model bisa dilihat/diganti kapan saja di **Pengaturan → Model lokal**.

Bisa dimatikan di sakelar **Unduh otomatis model terbaik**.

## Lokasi penyimpanan model (tahan update)

- Model disimpan di penyimpanan internal aplikasi secara default, di folder khusus aplikasi pada kartu SD (`Android/data/id.notula.app/files`), atau di folder yang kamu pilih sendiri lewat pemilih folder sistem (SAF). Build Google Play tidak meminta izin All files access; APK GitHub/non-Play mendeklarasikan `MANAGE_EXTERNAL_STORAGE` hanya untuk membaca/menulis folder publik opsional `/sdcard/Notula/models` (penyimpanan internal, khusus aplikasi, atau SAF tetap bisa dipakai).
- Berkas internal/khusus aplikasi bertahan saat update tetapi terhapus saat uninstall; berkas di folder SAF pilihanmu tetap ada di folder itu sampai kamu hapus sendiri.
- Unduhan di-staging internal dulu lalu disalin ke lokasi pilihan dengan verifikasi ukuran + SHA-256. Untuk penyimpanan SAF, salinan staging internal yang terverifikasi dipertahankan dan dipakai bila didukung (memakai ruang internal juga).

## Unduhan model di latar belakang

- Unduhan model Whisper/Qwen/pengenal pembicara/pengurang derau berjalan di **foreground service `dataSync`** dengan notifikasi progres (persen, MB, nama berkas, tombol Batal). Pindah aplikasi atau kunci layar tidak menghentikan unduhan ini.
- Unduhan memakai **HTTP Range** sehingga bisa dilanjutkan (`Lanjutkan`) setelah jaringan terputus; berkas `.part` disimpan.
- Setiap berkas diverifikasi **SHA-256** terhadap checksum resmi setelah selesai. Jika tidak cocok, berkas dihapus dan status menjadi “Checksum tidak cocok — unduh ulang”.
- Tombol **Periksa checksum model** memverifikasi ulang model Whisper dan Qwen terpasang; model pembicara dan pengurang derau diverifikasi saat dibuka/diunduh.
- Pengecekan ruang penyimpanan sebelum mengunduh.

## Perlindungan model lokal (anti-hang)

- Sebelum memakai model lokal, aplikasi mengecek **RAM tersedia** (bobot model × 1,6 + 450 MB). Model yang tidak muat otomatis dilewati dan dipilih model terpasang terbaik yang muat.
- Berkas model divalidasi terhadap **ukuran resmi persis** dan **SHA-256**; unduhan terpotong/berubah ditolak sebelum dimuat (mencegah native abort/aplikasi tertutup).
- Inferensi memakai maksimal **2–3 thread** dengan prioritas latar, dan potongan 1–2 detik **digabung** menjadi 4–12 detik agar CPU tidak dipanggil berulang untuk jendela 30 detik.
- Jika RAM menipis saat merekam, sesi dihentikan dengan pesan yang jelas, bukan crash.

## Batasan sistem Android (penting)

- Rekaman audio aplikasi lain memerlukan **Android 10+** dan izin tangkapan layar. Ini adalah API resmi Android; tanpa root tidak ada cara lain.
- Aplikasi sumber **boleh menolak** dibagikan audionya (`allowAudioPlaybackCapture=false`). WhatsApp dan sebagian pemutar DRM melakukannya. Solusinya: ekspor/simpan voice note sebagai file, lalu pakai **File → impor audio**.
- **Panggilan suara** tidak dapat direkam langsung oleh aplikasi pihak ketiga. Gunakan mode **Mikrofon** dengan pengeras suara.
- Transkripsi lokal berjalan di perangkat: kecepatan ±1–3× realtime tergantung CPU HP. Mode API lebih cepat dan lebih akurat untuk bahasa campuran.
- Mode API mengirim potongan audio ke penyedia yang dipilih. Mode lokal tidak mengirim audio; teks transkrip hanya dikirim ke Google Translate bila terjemahan **Google (online)** dipilih (unduhan model/bahasa tetap memakai jaringan). Jika mesin cloud Gemini opsional dipilih, Gemini menerjemahkan di dalam permintaan cloud yang sama; dengan Selalu terjemahkan mati, teks non-Latin tetap perlu diterjemahkan ke bahasa output beraksara Latin, yang memakai Google Translate bila Google (online) dipilih.

## Build

Prasyarat: JDK 17, Android SDK 36 (`compileSdk = 36`), NDK 27.3, CMake 3.22.

```bash
./gradlew :app:assembleDebug          # APK debug
./gradlew :app:assembleRelease        # APK release (ditandatangani bila keystore.properties ada)
./gradlew :app:bundleRelease -Pplay=true   # AAB Play (butuh keystore-play.properties)
```

Konfigurasi tanda tangan dibaca dari `keystore.properties` lokal opsional
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); build bundle Play memakai `keystore-play.properties` opsional — jangan pernah commit keystore (`*.jks` di-gitignore). CI untuk tag rilis membutuhkan kedua secret `CI_KEYSTORE_B64` dan `CI_KEYSTORE_PASSWORD`. Kebijakan privasi: https://kilvz.github.io/notula/privacy-policy.html

APK hasil build: `app/build/outputs/apk/release/app-release.apk` bila ditandatangani `keystore.properties`, selain itu `app-release-unsigned.apk`; CI tag mengganti namanya menjadi `notula-<tag>-arm64-v8a.apk` setelah signing (wajib pada tag rilis).

## Struktur

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  jniLibs/                 library native sherpa-onnx / ONNX Runtime siap pakai
  assets/                  label YAMNet dan teks lisensi pihak ketiga
  java/id/notula/app/
    capture/               Pelacak aplikasi via Akses penggunaan (tanpa Accessibility Service)
    core/                  model, preferensi, bus state, penyimpanan sesi
    overlay/               layanan overlay caption mengambang
    service/               foreground service perekaman, transkripsi & unduhan
    stt/                   mesin STT (Whisper lokal, Qwen, API, VAD, decoder file)
    ui/                    Compose: Live, Riwayat, Pengaturan, sheet
    update/                pemeriksa rilis/pembaruan GitHub
    util/                  WAV, resampler, format waktu, hash, drawable
  java/com/k2fsa/sherpa/onnx/  binding Kotlin sherpa-onnx
```

## ⭐ Beri bintang di repo ini

Jika Notula membantu Anda — mengikuti percakapan, panggilan, kelas, atau video lewat caption langsung — silakan beri ⭐ [bintang di GitHub](https://github.com/kilvz/notula/stargazers). Tidak berbayar, membantu orang lain menemukan proyek ini, dan menyemangati pengembangan berkelanjutan. Terima kasih!

## Lisensi komponen

- whisper.cpp — MIT.
- sherpa-onnx — Apache-2.0.
- ONNX Runtime — MIT.
- Google ML Kit — Google Terms of Service.
- TensorFlow Lite / LiteRT (deteksi bunyi YAMNet) — Apache-2.0.
- AndroidX / Jetpack Compose, Kotlin, OkHttp, Apache Commons Compress, Google Guava, Material Icons — Apache-2.0.
- Label AudioSet — CC BY 4.0 (dataset) / CC BY-SA 4.0 (ontologi dan terjemahan Indonesia).
- Model unduhan — Whisper (MIT), Qwen3-ASR, 3D-Speaker CAM++, VoxLock, DPDFNet (Apache-2.0), GTCRN (MIT).
- Font Google Fonts — SIL Open Font License 1.1.
- Teks lisensi dan atribusi lengkap: `app/src/main/assets/licenses.txt`.
- Kode aplikasi ini dibuat khusus untuk proyek Notula.
- Library native: whisper.cpp disertakan dari sumber di `app/src/main/cpp/whisper.cpp`; sherpa-onnx dan ONNX Runtime disertakan sebagai binary siap pakai di `app/src/main/jniLibs/` (lihat rilis upstream masing-masing untuk asal-usulnya).
