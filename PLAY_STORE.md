# Catatan Rilis Play Store — Notula

Dokumen ini untuk pengisian Play Console (App access, Data Safety, deklarasi
foreground service) dan pengujian reviewer. Varian ini dibangun dari branch
`playstore` dengan:

```
./gradlew bundleRelease -Pplay=true
```

Hasilnya AAB yang ditandatangani upload keystore di
`keystore-play.properties` (file lokal, tidak masuk repo). ABI dalam bundle:
`arm64-v8a` + `x86_64`.

## Instruksi akses untuk reviewer (tidak perlu akun)

Aplikasi **tidak memiliki login**. Inti aplikasi dapat langsung diuji tanpa
kunci API apa pun:

1. Buka aplikasi → perizinan mikrofon bila diminta.
2. Unduh model lokal (internet diperlukan sekali): **Atur → Mesin transkripsi
   → Lokal**, unduh **Base Q5 (≈60 MB)** atau **Base (≈142 MB)**, tunggu selesai.
3. Kembali ke layar utama → tombol mikrofon besar → bicara → tekan STOP.
   Transkrip muncul di layar. Impor berkas audio juga tersedia lewat tombol
   **File** di baris chip.
4. Caption mengambang: ketuk **Overlay**, lalu ketuk lingkaran kecil di layar.
   Panel teks mengikuti transkripsi terbaru; pegang (seret) lingkaran untuk
   memindah, seret handle ▸ di sudut kanan bawah panel untuk mengubah ukuran.
5. Pembatasan per aplikasi (opsional): di Atur → Sumber suara aktifkan
   “Batasi ke aplikasi tertentu”, pilih aplikasi dari daftar, lalu berikan
   **Akses penggunaan** bila diminta (pengaturan sistem). Tanpa izin tersebut
   pembatasan tidak aktif.
6. Pengenalan pembicara (opsional): unduh model pengenal suara di
   **Atur → Pembicara → Profil suara** (±30 MB, sekali). Rekaman akan diberi
   label “Suara Pria/Wanita” otomatis; ketuk label pada baris transkrip untuk
   memberi nama orangnya, dan nama itu dikenali pada sesi berikutnya.

### Mesin cloud (opsional, BYOK)

Mesin OpenAI/Groq/Gemini/ElevenLabs/Deepgram/server sendiri bersifat
*bring-your-own-key*: berfungsi hanya setelah penguji memasukkan kunci
miliknya sendiri di **Atur → konfigurasi mesin**. Tidak ada kunci demo yang
ditanam di aplikasi. Langkah membuat kunci gratis: Groq
(console.groq.com/keys) atau Google AI Studio (aistudio.google.com/apikey).
Peninjau dapat melewati seluruh mesin cloud; jalur lokal di atas sudah
mencakup seluruh fungsi inti.

### Foreground service (untuk demonstrasi video)

- **microphone**: sesi perekaman mic menampilkan notifikasi
  “Perekaman & transkripsi” selama berjalan.
- **mediaProjection**: mode “Suara aplikasi” meminta persetujuan tangkapan
  layar sistem setiap sesi sebelum notifikasi layanan tampil.
- **dataSync**: notifikasi unduhan model selama model diunduh.

## Ringkasan isi formulir Data Safety

| Jenis data | Dikumpulkan | Dibagikan | Diproses di perangkat | Untuk iklan | Dapat dihapus pengguna |
|---|---|---|---|---|---|
| Audio (rekaman suara) | Ya | Hanya ke penyedia cloud yang dipilih pengguna sendiri (opsional) | Ya (default untuk mesin lokal) | Tidak | Ya (hapus sesi / uninstall) |
| Teks transkrip | Ya | Ke Google Translate hanya bila terjemahan online aktif | Ya (ML Kit offline tersedia) | Tidak | Ya |
| Berkas audio impor | Ya | Hanya bila mesin cloud dipilih | Ya | Tidak | Ya |
| Kunci API pengguna | Ya (tersimpan terenkripsi di perangkat) | Tidak | Tidak berlaku | Tidak | Ya (kosongkan kunci di pengaturan) |
| ID perangkat/Iklan | Tidak | — | — | — | — |
| Analitik/crash SDK | Tidak ada | — | — | — | — |

- Data terenkripsi dalam perjalanan: **Ya** (HTTPS; cleartext hanya localhost).
- Kebijakan privasi: https://kilvz.github.io/notula/privacy-policy.html

## Perbedaan varian Play vs build GitHub

- Tidak ada pemeriksaan/pembaruan dari GitHub (pembaruan lewat Google Play).
- Lokasi model dipilih pengguna: internal aplikasi (default), folder aplikasi
  di kartu SD (`Android/data`), atau folder pilihan sendiri melalui pemilih
  folder sistem SAF (izin per-folder yang persisten, tanpa
  `MANAGE_EXTERNAL_STORAGE`). Unduhan disimpan sementara di internal lalu
  disalin ke lokasi pilihan; saat dipakai, model dimuat dari salinan
  sementara di internal (sekali salin, lalu dipakai ulang).
- Tidak ada layanan aksesibilitas dan tidak ada izin `QUERY_ALL_PACKAGES`.
  Daftar aplikasi untuk penyaringan sumber suara hanya berisi aplikasi yang
  bisa diluncurkan, melalui deklarasi `<queries>` ACTION_MAIN/LAUNCHER.
  Deteksi aplikasi yang sedang tampil memakai **Usage Access** yang diberikan
  pengguna di Pengaturan sistem (tanpa membaca isi layar); tanpa izin itu,
  penyaringan per-aplikasi tidak aktif dan audio tetap ditranskrip.
- Deteksi bunyi (YAMNet) berjalan lewat LiteRT, penerus TensorFlow Lite.
  Library native LiteRT yang dipakai sudah mendukung 16 KB page size,
  sehingga fitur tetap tersedia tanpa memblokir syarat rilis Play.
- Target Android 16 (API 36); semua library native terverifikasi aligned
  16 KB di bundle.
