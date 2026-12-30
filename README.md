<p align="center"><img src="docs/images/imacpad6-icon.svg" width="128" alt="Logo iMacPad6"></p>

# iMacPad6

macOS Apple silicon di **Xiaomi Pad 6** (`pipa`, Snapdragon 870, Adreno 650). Hanya untuk tablet itu: di perangkat lain aplikasi menampilkan pemberitahuan dan tidak berjalan.

> **Ini versi modifikasi** dari [Hamachi-emu](https://github.com/ushiushim0/Hamachi-emu) karya ushiushim0, diubah sejak 26 Desember 2026. Hampir seluruh kerja intinya milik proyek asli.

> **Status: eksperimental.** Di satu Pad 6 asli (8 GB), macOS 13 menyala sampai desktop dan digambar GPU lewat Turnip, dengan 1 sampai 28 frame per detik menurut lognya: saat memori sempit, gambar bisa tersendat lama. Sebelum 1.4.3 prosesnya beberapa kali dimatikan dari luar (sinyal 9); di satu sesi sekitar 20 menit dengan 1.4.3 itu tidak terjadi. Versi 6 GB belum pernah dicoba.

## Yang diubah untuk Pad 6

| Bagian | Hamachi-emu | iMacPad6 |
|---|---|---|
| CPU Mac | Boleh berjalan di inti mana pun | Hanya di empat inti cepat (Cortex-A77, cpu4–7), maksimal 4 CPU. Bisa dimatikan untuk membandingkan. |
| Kompilasi pipeline GPU | Di inti yang dipilih kernel | Ikut di inti cepat bila CPU Mac dikunci di sana, supaya tidak tergeser ke Cortex-A55 dan gambarnya terlewat (belum diukur di Pad 6) |
| Shader macOS 13 dan sebelumnya | Shader dengan `memset`/`memcpy` gaya lama ditolak, misalnya milik SceneKit | Diterjemahkan ([engine/metal2vulkan.patch](engine/metal2vulkan.patch)) |
| Instruksi SHA-3 dan JavaScript (`FJCVTZS`) | Dijalankan lewat fungsi C karena tidak ada di Cortex-A77 | Diterjemahkan langsung menjadi kode ARMv8.2 |
| Layar Mac | 1920 × 1080 | 1280 × 800 secara bawaan (sekitar separuh piksel), 16:10 seperti panelnya. Pilihan lain: 1472 × 920, 1920 × 1200, 2880 × 1800. |
| Panel | Mengikuti Android (sampai 144 Hz) | 60 Hz selama Mac tampil, sama dengan layar Mac |
| Memori Mac | Di berkas penyimpanan pada perangkat 8 GB ke bawah | Di RAM bila memori bebas cukup, atau bila sisanya muat di swap terkompresi. Penyimpanan hanya jalan terakhir |
| Driver GPU | Dipilih untuk tiap Mac | Turnip yang terpasang dipakai otomatis; daftar unduhan hanya untuk Adreno 650 |

Ukuran layar tetap, jadi pilihan "layar adaptif" dan "Paskan layar" dihapus.

## Kebutuhan

- Xiaomi Pad 6 dengan Android 13 atau lebih baru. RAM 8 GB lebih baik; model 6 GB akan sesak.
- Ruang kosong sekitar 45 GB saat memasang, sekitar 20 GB sesudahnya.

## Memulai

1. Pasang `iMacPad6.apk`. Aplikasi ini terpisah dari Hamachi-emu dan tidak menimpanya.
2. Ketuk **New Mac**. Bila muncul peringatan driver, ketuk **Choose a GPU driver** dan unduh yang bertanda **Recommended**. Tanpa Turnip layar Mac tetap hitam, karena driver bawaan hanya Vulkan 1.1.
3. Pilih versi macOS, lalu mulai. Hamachi-emu mencatat sekitar satu jam di ponsel kelas atas; di Pad 6 bisa lebih lama. Biarkan aplikasi terbuka dan tablet diisi daya.

## Setup macOS dari aplikasi (eksperimental)

Halaman bahasa dan Setup Assistant macOS lambat di tablet ini. Di Home, ketuk **Set up before starting** saat Mac mati, lalu isi nama, sandi, dan bahasa. Bisa untuk Mac baru dan untuk Mac yang berhenti di halaman bahasa.

Caranya sama untuk semua versi macOS. Start berikutnya masuk sebentar ke mode *single-user* milik macOS sendiri, tanpa desktop, dan aplikasi mengetikkan sebuah skrip lewat port serial. Di sana macOS membuka disknya (yang sejak macOS 13 terenkripsi, sehingga aplikasi tidak bisa menulisnya), membuat akun dengan layanan akunnya sendiri, lalu mencoba sandinya. Baru sesudah itu halaman bahasa dan Setup Assistant dilewati, dan Mac mulai ulang seperti biasa.

- Biarkan aplikasi terbuka selama itu; yang tampak hanya tulisan **Setting up macOS (1 of 3)** sampai **(3 of 3)**.
- Bila satu langkah gagal, semuanya dibatalkan dan setup bawaan macOS muncul seperti biasa. Akun dan folder yang sudah ada tidak disentuh.
- Sandi tersimpan sebagai teks biasa di folder Mac sampai start itu membacanya, jadi pakai sandi khusus untuk Mac ini.

Yang sudah diuji, di komputer dan bukan di tablet: di macOS 13.6 yang terpasang penuh dengan disk terenkripsi, akun dibuat, sandinya diterima, dan start berikutnya masuk sendiri ke sesi akun itu. Di macOS 12.6, 14.6.1, 15.6.1, 26.6.2, dan 27.3 baru mode single-user yang terbukti menerima dan menjalankan skrip, di sistem pemulihannya. Belum terbukti: pembuatan akun di versi selain 13.6, dan Xiaomi Pad 6 yang asli.

Menu **···** saat Mac berjalan menunjukkan apakah akselerasi GPU menyala, dengan driver apa, dan apakah ada gambar yang terlewat.

Bila Mac berhenti sendiri, Home menampilkan alasan yang dicatat Android dan tombol **Share logs**.

## Memori

Saat memori tablet menipis, aplikasi meminta sebagian memori Mac kembali lewat *balloon*. macOS 15 dan yang lebih baru mengabaikan permintaan itu sampai 1.4.5, karena drivernya hanya mendengar perangkat yang memakai MSI-X. Di Pad 6 asli dengan macOS 27.2, Android menghentikan Mac pada 291 MB memori bebas. Sejak 1.4.6 balloon memakai MSI-X.

Memori Mac di berkas penyimpanan ternyata lambat dan tidak melindungi dari penghentian: dengan 1.4.6 di macOS 27.2, tablet membaca ulang sekitar 100.000 halaman per menit dan Mac tetap dihentikan dari luar setelah 14 menit, saat 2,3 GB memori masih bebas. 1.4.7 karena itu memakai RAM dan swap terkompresi lebih dulu, tetapi itu saja tidak cukup: Mac dihentikan lagi dengan kedua cara, pada 3,7 GB dan 0,9 GB memori tersedia, sementara swap 7 GB belum terpakai.

Dugaan terkuat sekarang adalah *Simple LMK*, penghenti di dalam kernel yang dipakai sebagian ROM Pad 6 (ada di sumber kernel ROM yang terbuka; di tablet yang mengirim log belum dipastikan). Ia tidak melihat berapa memori yang tersisa. Begitu kernel sulit menemukan halaman untuk dibebaskan, aplikasi terbesar bisa dihentikan, juga yang sedang tampil. Sejak 1.4.8 aplikasi memindahkan sendiri memori Mac yang jarang dipakai ke swap terkompresi, sedikit demi sedikit, mulai saat memori tersedia turun di bawah sekitar 2,6 GB. Ini butuh `/proc/self/reclaim` di kernel (atau Linux 5.4 ke atas); bila tidak ada, memori Mac diminta kembali lebih awal. Hasilnya di Pad 6 belum diuji. Baris `hayate: tidy:` di log menunjukkan apakah bagian ini aktif.

Di tablet 8 GB, macOS 13 adalah pilihan yang paling ringan.

## Memperbesar disk Mac (eksperimental)

Di pengaturan Mac, bagian Storage, saat Mac mati. Disk tidak bisa diperkecil lagi.

Partisi pemulihan macOS berada di ujung disk, jadi disalin dulu ke ujung yang baru, dibaca ulang, dan dibandingkan. Baru setelah itu tabel partisi diubah, dengan isi lamanya tersimpan. Bila aplikasi tertutup di tengah jalan, disk kembali seperti semula. Susunan disk yang tidak dikenali ditolak tanpa diubah.

Pada start berikutnya macOS memakai ruang baru itu lewat satu tugas yang menghapus dirinya sendiri. Bila ruangnya tidak bertambah, jalankan di Terminal: `sudo diskutil apfs resizeContainer disk0s2 0`.

Sudah diuji pada salinan disk buatan, termasuk proses yang dimatikan di setiap langkah, tetapi belum pada Mac sungguhan di Pad 6.

## Sinyal refresh layar (eksperimental)

Di pengaturan Mac, bagian Display. Mesin memberi tahu macOS 60 kali per detik bahwa layarnya diperbarui. Tanpa sinyal ini, wallpaper bergerak bisa diam bila tidak ada hal lain yang digambar. Bawaannya mati karena belum diuji di Pad 6.

## iPadOS (eksperimental)

Buka **iPadOS** di bilah kiri (saat tablet tegak: ikon Settings, lalu **iPadOS (experimental)**).

iPadOS tidak bisa dipasang sendiri seperti macOS, karena berkas iPadOS dari Apple tidak berisi kernel dan bootloader untuk mesin virtual. Yang tersedia adalah iPad di **Simulator Xcode**, di dalam Mac: bisa untuk Safari, Settings, dan aplikasi buatan sendiri. Tidak ada App Store.

- Butuh macOS 26.6 ke atas, disk Mac 96 GB atau lebih, dan sekitar 60 GB penyimpanan kosong (perkiraan). Halaman itu memeriksanya dan membuatkan Mac yang cocok.
- Perintahnya tinggal disalin di halaman itu, lalu di dalam Mac pilih **Type copied text** pada menu kanan bawah.

## Cara menyentuh

Diganti lewat menu **···** saat Mac berjalan, atau di pengaturan Mac.

| Mode | Satu jari | Tahan | Dua jari |
|---|---|---|---|
| **Direct pointer** | Ketuk = klik, geser = menarik | Klik kanan | Gulir |
| **Native touch** | Ketuk = klik, geser = gulir | Lalu geser = menarik, lalu lepas = klik kanan | Gulir |
| **Trackpad** | Menggerakkan kursor, ketuk = klik | Lalu geser = menarik | Gulir |

Di semua mode, ketuk dengan dua jari untuk klik kanan dan tiga jari untuk keyboard. Native touch bekerja lewat kursor, karena macOS mengabaikan layar sentuh USB.

Sejak macOS 14, mengetuk wallpaper menyembunyikan semua jendela. Untuk mematikannya: System Settings > Desktop & Dock > **Click wallpaper to reveal desktop** > **Only in Stage Manager**. Setup dari aplikasi mematikannya untuk akun baru.

## Wi-Fi dan Apple Account

Internet Mac adalah internet tablet: begitu tablet tersambung, Mac ikut tersambung lewat kabel jaringan virtual (**Ethernet** di System Settings > Network). Halaman Wi-Fi di dalam macOS kosong karena Mac virtual tidak punya kartu Wi-Fi. Baris **Wi-Fi** di menu **···** menampilkan sambungan tablet dan membuka pilihan Wi-Fi Android.

Masuk ke Apple Account di System Settings atau App Store tidak bisa di Mac ini. Untuk Mac virtual, [Apple hanya mendukungnya](https://support.apple.com/en-au/120468) di atas komputer Mac, dengan macOS 15 atau lebih baru di keduanya, dan App Store tidak termasuk. Baris **Apple Account** di menu yang sama menyalin alamat iCloud.com untuk dibuka di Safari.

## Agar lebih ringan

- **Pakai Suspend, jangan Shut Down.** Setiap kali menyala, macOS mengerjakan tugas latar beberapa menit.
- Matikan Siri dan Apple Intelligence.
- Nyalakan **Reduce transparency** (System Settings > Accessibility > Display).
- Matikan indeks Spotlight: `sudo mdutil -a -i off` (`on` untuk mengembalikan).
- Nyalakan **Reduce motion** (System Settings > Accessibility > Motion).
- Jangan sampai panas. Pengisian cepat saat dipakai dapat menurunkan kecepatan CPU.
- Aplikasi dan halaman yang baru pertama dibuka selalu lebih lambat, karena kodenya sedang diterjemahkan.
- Matikan Mac dengan Shut Down sebelum memperbarui aplikasi. Mac yang di-suspend hanya bisa dilanjutkan oleh versi yang sama.

## Melaporkan masalah

Buka **About > Check this tablet** (di bilah kiri; saat tablet tegak, lewat ikon Settings), lalu lampirkan berkasnya di [Issues](../../issues). Laporkan ke sini, bukan ke proyek asli.

## Membangun

Linux, tanpa Gradle: `./build-all.sh`. Rinciannya di [docs/BUILDING.md](docs/BUILDING.md). Perubahan engine ada di [engine/pad6.patch](engine/pad6.patch), perubahan penerjemah shader di [engine/metal2vulkan.patch](engine/metal2vulkan.patch).

## Lisensi dan kredit

GPL-3.0-or-later ([LICENSE](LICENSE)); komponen pihak ketiga di [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

- [Hamachi-emu](https://github.com/ushiushim0/Hamachi-emu) dan [hamachi-engine](https://github.com/ushiushim0/hamachi-engine/tree/hamachi) oleh ushiushim0, dari [Henge](https://github.com/Leviidev/Henge)
- [iDream](https://github.com/JacobSalih/iDream) oleh JacobSalih, juga turunan Henge (GPL-3.0): gagasan memperbesar disk dan temuan tentang sinyal refresh layar. Kodenya di sini ditulis ulang untuk Android.
- [metal2vulkan](https://github.com/steelbrain/metal2vulkan) ([perubahan Hamachi-emu](https://github.com/ushiushim0/metal2vulkan/tree/hamachi))
- `idevicerestore`, `libimobiledevice`, `libplist`, `libirecovery`, `usbmuxd`, `libzip`, `mbedtls`, [libslirp](https://gitlab.freedesktop.org/slirp/libslirp), [LZFSE](https://github.com/lzfse/lzfse), [libadrenotools](https://github.com/bylaws/libadrenotools)

## Penafian

- **Tidak berafiliasi dengan, didukung, atau disponsori Apple Inc.** iMac, Mac dan macOS adalah merek dagang Apple. Juga tidak terkait dengan Xiaomi.
- macOS dan boot ROM adalah perangkat lunak Apple dan tidak disertakan di sini; aplikasi mengunduhnya langsung dari Apple.
- Lisensi macOS hanya mengizinkan virtualisasi pada perangkat keras bermerek Apple. Mematuhinya adalah tanggung jawab Anda.

---

**English:** a modified version of Hamachi-emu (changed since 26 December 2026) for the Xiaomi Pad 6 only. On one real Pad 6 (8 GB), macOS 13 has reached its desktop, drawn by the GPU at 1 to 28 frames a second by its log, slowest when memory is short; before 1.4.3 the process was killed from outside (signal 9) several times, and in one session of about 20 minutes with 1.4.3 it was not. Build with `./build-all.sh`; GPL-3.0-or-later; not affiliated with Apple.
