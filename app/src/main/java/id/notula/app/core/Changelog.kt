package id.notula.app.core

/** Riwayat perubahan yang ditampilkan di Tentang. */
object Changelog {
    data class Entry(val version: String, val notes: List<String>)

    val entries = listOf(
        Entry(
            "1.40", listOf(
                "Varian Google Play: target Android 16 dengan dukungan perangkat 16 KB page size",
                "Tanpa izin akses semua file; daftar aplikasi & deteksi sumber suara sesuai kebijakan Play",
                "Kunci API pengguna kini terenkripsi di perangkat",
                "Menu Lisensi komponen di Pengaturan > Tentang",
                "Pilihan lokasi penyimpanan model: internal, kartu SD, atau folder pilihan (SAF)",
                "Deteksi bunyi aktif kembali di Play Store lewat LiteRT (16 KB aligned)",
                "Pembaruan melalui Google Play (bukan GitHub)",
                "Wizard pengaturan awal saat pertama kali dibuka (mulai dari pilihan bahasa)"
            )
        ),
        Entry(
            "1.39", listOf(
                "Overlay: caption otomatis mengikuti baris terbaru saat transkripsi (bisa digulir ke atas untuk membaca sebelumnya)",
                "Perbaikan handle resize overlay yang tertinggal: panah ◢ kini selalu menempel di sudut kanan bawah panel",
                "Reset ukuran overlay (ketuk dua kali handle) tidak lagi melompat ke baris atas",
                "Pengenalan suara lebih toleran untuk segmen pendek; profil pria tidak cocok dengan suara wanita",
                "Rekam sampel sunyi/terlalu pelan ditolak agar tidak mencemari profil suara",
                "Perbaikan duplikat profil saat mengganti nama ke nama yang sudah ada + proteksi crash dimensi embedding",
                "Mode Mic+aplikasi: potongan audio dari sumber berbeda tidak dicampur dalam satu batch"
            )
        ),
        Entry(
            "1.38", listOf(
                "Diarization: satu orang tidak lagi mudah terpecah jadi Pria 1/2/3",
                "Ambang pengelompokan diturunkan ke 42% dan bisa diatur (Atur > Pembicara > Kepekaan pengelompokan)",
                "Klaster dibandingkan dengan semua sampel suara, bukan hanya rata-rata",
                "Pria dan wanita yang jelas berbeda tidak digabung jadi satu label"
            )
        ),
        Entry(
            "1.37", listOf(
                "Perbaikan utama: crash (SIGSEGV) saat pengenalan suara — tipe stream native salah",
                "Label pembicara & profil suara sekarang benar-benar berfungsi",
                "Diagnostik: lihat alasan aplikasi terakhir tertutup (crash native, memori habis, dll.)",
                "Verifikasi ukuran + checksum model pengenal suara"
            )
        ),
        Entry(
            "1.36", listOf(
                "Perbaikan crash saat merekam sampel suara ketika transkripsi masih berjalan",
                "Rekam profil suara sekarang meminta transkripsi dihentikan dulu",
                "Penutupan mesin pengenal suara lebih aman saat sesi berhenti",
                "Overlay: resize lebih andal, panel tidak bisa keluar layar",
                "Ketuk dua kali tanda ◢ untuk mengembalikan ukuran overlay"
            )
        ),
        Entry(
            "1.35", listOf(
                "Diarization ringan: pembicara tak dikenal otomatis dipisah jadi Pria 1, Wanita 2, Orang 1, …",
                "Beri nama satu baris, semua baris pembicara yang sama ikut dinamai",
                "Bisa dimatikan: Atur > Pembicara > Kelompokkan pembicara tak dikenal"
            )
        ),
        Entry(
            "1.34", listOf(
                "Kenali pembicara: label Suara Pria/Wanita otomatis dari pitch",
                "Profil suara: beri nama pembicara di transkrip, aplikasi belajar dari sampel itu",
                "Baris lain dengan suara mirip ikut dinamai; label muncul di transkrip & overlay"
            )
        ),
        Entry(
            "1.33", listOf("Transparansi lingkaran overlay bisa diatur")
        ),
        Entry(
            "1.32", listOf(
                "Overlay baru: lingkaran kecil transparan tetap tampil di aplikasi",
                "Panel teks mengembang dari lingkaran dengan animasi halus"
            )
        ),
        Entry(
            "1.31", listOf("Perbaikan istilah label bunyi (child speech = suara anak, dll.)")
        ),
        Entry(
            "1.30", listOf(
                "Terjemahan default Google Translate (lebih natural) + fallback ML Kit offline",
                "Label bunyi otomatis berbahasa Indonesia (521 label)",
                "Pesan incompatible Kotlin di build dihilangkan"
            )
        ),
        Entry(
            "1.29", listOf(
                "Terjemahan selalu aktif (default) agar transkrip full Indonesia",
                "Label bunyi lebih lengkap dalam bahasa Indonesia"
            )
        ),
        Entry(
            "1.28", listOf(
                "Teks Cina/Rusia pendek tetap diterjemahkan (deteksi via aksara)",
                "Terjemahan diberi waktu unduh model pertama kali"
            )
        ),
        Entry(
            "1.27", listOf(
                "Pilihan model tidak lagi dinaikkan otomatis (hanya turun)",
                "Fallback Qwen ke Whisper dengan catatan yang jelas",
                "Pemantauan RAM & penghentian aman sebelum crash"
            )
        ),
        Entry(
            "1.26", listOf(
                "Cek izin otomatis saat aplikasi dibuka/di-resume",
                "Kartu Izin aplikasi + tombol minta izin"
            )
        ),
        Entry(
            "1.25", listOf("Lima chip sumber dalam satu baris penuh (lebar sama)")
        ),
        Entry(
            "1.24", listOf(
                "Deteksi bunyi on-device (YAMNet): hujan, benturan, tepuk tangan, dll.",
                "Bunyi tampil huruf kecil dengan timing, bisa dimatikan"
            )
        ),
        Entry(
            "1.23", listOf(
                "Build publik tanpa model Mocay bawaan",
                "Pemeriksa pembaruan dari GitHub Releases",
                "Changelog di layar Tentang"
            )
        ),
        Entry(
            "1.22", listOf(
                "Bahasa aplikasi (output) + terjemahan on-device ML Kit",
                "Teks Cina/Rusia/Arab otomatis jadi huruf Latin"
            )
        ),
        Entry(
            "1.21", listOf(
                "Tombol Hapus di baris chip",
                "Hapus riwayat ikut membersihkan layar transkrip",
                "Section impor file di Pengaturan dihapus"
            )
        ),
        Entry(
            "1.20", listOf(
                "Banner Qwen yang salah sudah diperbaiki",
                "Karakter panah yang tampil sebagai ñ diganti"
            )
        ),
        Entry(
            "1.19", listOf(
                "Model disimpan di /Notula/models (tahan update & uninstall)",
                "Uji kecepatan otomatis dihapus"
            )
        ),
        Entry(
            "1.18", listOf(
                "Satu daftar model (Whisper + Qwen)",
                "Status unduhan Qwen lebih jelas"
            )
        ),
        Entry(
            "1.17", listOf(
                "Unduhan di background + notifikasi progres",
                "Resume HTTP Range + verifikasi SHA-256"
            )
        ),
        Entry(
            "1.16", listOf("Checksum, lanjutkan unduhan, badge AKTIF yang benar")
        )
    )
}
