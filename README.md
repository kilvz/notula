# Notula — suara jadi teks, langsung

Aplikasi Android (Kotlin + Jetpack Compose) yang menampilkan ucapan sebagai teks secara langsung, dari mikrofon maupun audio aplikasi lain (video, voice note, musik), dengan mesin transkripsi lokal **atau** API premium.

## Fitur

- **Tiga sumber audio**
  - Mikrofon (termasuk panggilan dengan speaker).
  - Suara aplikasi lain lewat `AudioPlaybackCapture` (Android 10+).
  - Mic + aplikasi sekaligus.
- **Penyaringan per aplikasi** — hanya transkrip audio dari aplikasi yang dipilih (memakai Accessibility Service untuk mengetahui aplikasi terdepan). Daftar berisi **semua aplikasi terpasang** dan bisa dicari.
- **Caption mengambang (overlay)** — gelembung + panel caption di atas film/video/aplikasi lain.
  - Mengaktifkan overlay **langsung mulai merekam**.
  - Tombol **REC/STOP di panel overlay** (dan tekan-lama gelembung) untuk mulai/berhenti tanpa membuka Notula.
  - Otomatis tampil saat pindah dari Notula ke aplikasi lain; otomatis sembunyi saat Notula dibuka.
  - **Ukuran panel bisa di-resize** dengan menarik sudut kanan-bawah (◢); ukuran disimpan.
  - **Kontrol langsung di overlay**: tombol **A− / A+** (kecil-besar huruf), **Aa** (ganti font berikutnya), dan **STOP/REC**.
  - **Warna teks & warna latar panel** bisa dipilih (hitam, navy, ungu, marun, hijau, abu, putih), plus kepekatan latar, jumlah baris, rata teks, dan posisi geser.
- **Mesin transkripsi**
  - Lokal/offline: Whisper via whisper.cpp (99 bahasa). Pilihan: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, terbaik)**, Turbo FP16; bisa impor `.bin` sendiri.
  - **Qwen3-ASR 0.6B (eksperimental)** lewat sherpa-onnx: 30+ bahasa termasuk Indonesia, decoder 0,6B int8 (±940 MB, arm64, RAM ≥6 GB). Benchmark 2026 menunjukkan WER Indonesia ±5,0% vs Whisper large-v3-turbo ±8,8%, tetapi lebih lambat dan berat. Ditandai **Eksperimental** di UI; unduhan manual, bukan bagian dari auto-tune.
  - **Rekomendasi perangkat**: memilih model dari RAM/SoC/performa tanpa uji kecepatan yang lama.
- (Lama) Deteksi model terbaik otomatis: aplikasi menguji setiap model yang terunduh dengan contoh suara, menghitung WER (akurasi) dan kecepatan, lalu memilih yang terbaik untuk perangkat itu.
  - Android on-device (`SpeechRecognizer`) — instan, gratis, khusus mic.
  - **Built-in** — model **bawaan aplikasi** (whisper-large-v3-turbo lewat endpoint Groq, memakai key internal). Tidak perlu mengisi API key; hanya butuh internet. Menjadi mesin default.
  - **Groq** tetap tersedia sebagai **provider terpisah**: tempel API key sendiri, pilih model, dan gunakan kuota pribadi.
  - API lain: **Gemini 3 Flash** (gratis terbatas), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, dan endpoint OpenAI-compatible apa pun.
  - **Pemilih model otomatis**: setelah API key ditempel, daftar model diambil langsung dari penyedia (dengan label Gratis/Rekomendasi) — tidak perlu mengetik manual.
- **Bahasa aplikasi (output)** — transkrip bisa diterjemahkan ke bahasa tampilan (Indonesia/English/Melayu). Teks non-Latin (Cina, Rusia, Arab, Thailand) otomatis diubah ke huruf Latin. Terjemahan memakai **ML Kit on-device**: gratis, tanpa API key, dan offline setelah model ±30 MB diunduh sekali.
- **Impor file audio** (wav/mp3/m4a/ogg/opus) untuk voice note yang tidak bisa ditangkap langsung.
- **Tipografi transkrip**: 14 pilihan huruf (Inter, Poppins, Plus Jakarta, Space Grotesk, Lexend, Rubik, Nunito, Quicksand, JetBrains Mono, Lora, Merriweather, Playfair, Caveat + sistem) dengan pengatur ukuran, ketebalan, jarak huruf, dan tinggi baris.
- Riwayat sesi otomatis, salin/bagikan, mode gelap edge-to-edge, animasi waveform, dan notifikasi foreground service.
- Template overlay bisa diakses dari chip **Overlay** di layar Transkrip atau bagian *Caption mengambang* di Pengaturan.

## Cara pakai singkat

1. Buka **Atur → Mesin transkripsi**, pilih mesin.
   - **Lokal**: unduh model (Base ±142 MB) sekali, lalu transkripsi jalan tanpa internet.
   - **API**: tempel API key, model bisa diubah.
2. Pilih mode sumber di layar Transkrip: **Mikrofon / Suara aplikasi / Mic + aplikasi**.
3. Untuk audio aplikasi, Android akan menampilkan dialog izin "rekam atau siarkan" — setujui.
4. Untuk membatasi aplikasi tertentu: aktifkan **Filter aplikasi** dan pilih aplikasinya (butuh izin Accessibility; dibuka lewat tombol di pengaturan).
5. Tekan tombol mic untuk mulai/berhenti. Transkrip tersimpan otomatis di **Riwayat**.

## Fallback otomatis

Saat merekam, Notula memilih mesin yang benar-benar tersedia:

1. **Mesin pilihan** (mis. Built-in) jika internet ada.
2. **Whisper lokal** jika internet mati/tidak stabil dan model lokal sudah ada.
3. **Android built-in** (khusus mode mikrofon) jika model lokal belum ada.

Fallback ditampilkan sebagai banner **“Mode fallback”** di layar Transkrip dan tetap terlihat selama sesi. Mode sumber default adalah **Mikrofon**; untuk mode audio aplikasi, fallback ke Android tidak dipakai karena Android hanya bisa mengenali mikrofon.

## Rekomendasi mesin (per Desember 2026)

| Kebutuhan | Pilihan |
| --- | --- |
| Gratis & cepat | **Built-in / Groq** `whisper-large-v3-turbo` — 20 req/menit, 2.000/hari, 8 jam audio/hari |
| Gratis, paham konteks | **Gemini 3 Flash** (`gemini-3-flash-preview`) — kuota harian gratis |
| Akurasi tertinggi | **ElevenLabs Scribe v3** (`scribe_v3`) atau **OpenAI** `gpt-transcribe` |
| Akurasi lokal terbaik | **Qwen3-ASR 0.6B** (eksperimental, ±940 MB, arm64 + RAM ≥6 GB) — WER Indonesia ±5,0% |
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
- Berkas model divalidasi terhadap **ukuran resmi** (±2%); unduhan terpotong ditolak sebelum dimuat (mencegah native abort/aplikasi tertutup).
- Inferensi memakai maksimal **2–3 thread** dengan prioritas latar, dan potongan 1–2 detik **digabung** menjadi 4–12 detik agar CPU tidak dipanggil berulang untuk jendela 30 detik.
- Jika RAM menipis saat merekam, sesi dihentikan dengan pesan yang jelas, bukan crash.

## Batasan sistem Android (penting)

- Rekaman audio aplikasi lain memerlukan **Android 10+** dan izin tangkapan layar. Ini adalah API resmi Android; tanpa root tidak ada cara lain.
- Aplikasi sumber **boleh menolak** dibagikan audionya (`allowAudioPlaybackCapture=false`). WhatsApp dan sebagian pemutar DRM melakukannya. Solusinya: ekspor/simpan voice note sebagai file, lalu pakai **File → impor audio**.
- **Panggilan suara** tidak dapat direkam langsung oleh aplikasi pihak ketiga. Gunakan mode **Mikrofon** dengan pengeras suara.
- Transkripsi lokal berjalan di perangkat: kecepatan ±1–3× realtime tergantung CPU HP. Mode API lebih cepat dan lebih akurat untuk bahasa campuran.
- Mode API mengirim potongan audio ke penyedia yang dipilih. Mode lokal tidak mengirim apa pun.

## Build

Prasyarat: JDK 17, Android SDK 34, NDK 27.3, CMake 3.22.

```bash
gradle :app:assembleDebug          # APK debug
gradle :app:assembleRelease        # APK release bertanda tangan
```

Konfigurasi tanda tangan ada di `app/build.gradle.kts` dan dibaca dari `keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Ganti keystore sebelum distribusi publik.

APK hasil build: `app/build/outputs/apk/release/app-release.apk`.

## Struktur

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  java/id/notula/app/
    capture/               Accessibility service + pelacak aplikasi
    core/                  model, preferensi, bus state, penyimpanan sesi
    service/               foreground service perekaman & transkripsi
    stt/                   mesin STT (Whisper lokal, API, VAD, decoder file)
    ui/                    Compose: Live, Riwayat, Pengaturan, sheet
    util/                  WAV, resampler, format waktu
```

## Lisensi komponen

- whisper.cpp — MIT.
- Fonta Google Fonts — SIL Open Font License 1.1.
- Kode aplikasi ini dibuat khusus untuk proyek Notula.
