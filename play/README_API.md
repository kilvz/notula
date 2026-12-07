# Upload ke Play Store via Play Developer API (service account)

Tujuan: agen bisa mengunggah AAB dan memperbarui listing teks langsung dari
mesin build, tanpa login manual berulang. Pembuatan service account hanya
bisa dilakukan pemilik akun Google (klik di browser). Setelah itu, agen
menjalankan:

```
python3 scripts/play_upload.py \
  --keyfile ~/.notula-play/play-api.json \
  --aab /home/pplg/Notula-1.40-play.aab \
  --track internal
```

Skrip membuat edit, mengunggah bundle, memperbarui track `internal`,
memperbarui listing dari `play/metadata/<bahasa>/`, lalu commit.

## Langkah kamu (sekali saja, ±10 menit)

Prasyarat: akun Play Console aktif (biaya developer $25 sekali bayar +
verifikasi identitas selesai). Buka Play Console sekali dan setujui
perjanjian developer bila diminta — API tidak bisa melewati langkah ini.

### 1. Buat service account di Google Cloud

1. Buka https://console.cloud.google.com → buat proyek baru
   (nama bebas, mis. `notula-play`). Billing **tidak** diperlukan.
2. Menu **API dan Layanan → Perpustakaan** → cari
   **Google Play Android Developer API** → **Aktifkan**.
3. **IAM & Administrator → Akun Layanan → Buat akun layanan**:
   - Nama: `notula-play-api`
   - Peran/project: tidak perlu diberi peran project apa pun.
4. Pada akun layanan yang dibuat → tab **Kunci** → **Tambahkan kunci →
   Buat kunci baru → JSON** → unduh berkasnya.
5. Catat alamat email akun layanan, bentuknya:
   `notula-play-api@<project-id>.iam.gserviceaccount.com`

### 2. Beri akses di Play Console

1. Buka https://play.google.com/console → **Settings → Users and
   permissions** → **Invite users**.
2. Masukkan email service account dari langkah 1.5.
3. Di **App permissions**, pilih aplikasi Notula (atau semua aplikasi bila
   belum ada aplikasinya — undang ulang/ubah nanti setelah aplikasi dibuat).
4. Centang izin:
   - **Manage store listing** (untuk teks listing)
   - **Release to testing tracks** (internal/closed testing)
   - **Release to production** (centang hanya bila mau naik production via API)
5. Kirim undangan. Tunggu ±1–5 menit sampai aksesnya aktif.
6. Bila diminta menautkan proyek Google Cloud di Play Console
   (Settings → API access), pilih proyek yang sama dengan langkah 1.

### 3. Kirim berkas kunci ke agen

- Simpan berkas JSON itu sebagai `play-api.json`, lalu **kirim sebagai file**
  di chat ini (jangan tempel isinya sebagai teks).
- Agen akan menyimpannya di luar repo:
  `~/.notula-play/play-api.json` dengan izin `600`, dan tidak pernah
  meng-commit-nya ke Git.

## Yang tetap manual di Play Console

API di atas hanya mengunggah bundle + teks listing. Formulir berikut tetap
diisi di browser (isi jawabannya sudah disiapkan di `PLAY_STORE.md`):

- Data Safety
- Content rating (kuesioner IARC) dan target audiens
- Deklarasi foreground service + video demo
- Screenshot, feature graphic, ikon 512 (aset grafis bisa menyusul)
- Harga/negara (default mengikuti listing pertama)
