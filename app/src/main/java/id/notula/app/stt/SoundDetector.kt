package id.notula.app.stt

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale

/**
 * Deteksi bunyi non-ucapan memakai YAMNet (AudioSet, 521 kelas) via LiteRT.
 * Berjalan on-device; keluaran dipetakan ke istilah Indonesia.
 */
class SoundDetector(
    context: Context,
    private val threshold: Float = 0.35f,
    /** Bahasa label: "id"/"in" (termasuk varian region) = Indonesia, selain itu label AudioSet Inggris. */
    private val labelLang: String = "en"
) : Closeable {

    private val safeThreshold: Float =
        if (threshold.isFinite()) threshold.coerceIn(0f, 1f) else 0.35f

    private val useIndonesian: Boolean = run {
        val tag = labelLang.trim().lowercase(Locale.ROOT)
        val base = tag.substringBefore('-').substringBefore('_')
        base == "id" || base == "in"
    }

    private val appCtx = context.applicationContext

    private val labels: List<String> = appCtx.assets.open("yamnet_labels.txt")
        .bufferedReader().use { it.readLines() }.map { it.trim() }

    private val labelsId: List<String>? = try {
        val id = appCtx.assets.open("yamnet_labels_id.txt")
            .bufferedReader().use { it.readLines() }.map { it.trim() }
        if (id.size == labels.size) {
            // Hanya koreksi yang benar-benar bisa tampil: label ucapan
            // ("speech", "babbling", dst) selalu disaring ignored().
            val fixes = mapOf(
                "bellow" to "raungan"
            )
            id.mapIndexed { i, v ->
                fixes[labels[i].lowercase(Locale.ROOT)] ?: v
            }
        } else null
    } catch (e: Exception) {
        null
    }

    private val interpreter: Interpreter
    private val inputSize: Int
    private val input1d: Boolean
    private val output1d: Boolean
    private val inputArr: Array<FloatArray>
    private val outputArr: Array<FloatArray>
    private val ring: FloatArray
    private var pos = 0
    private var filled = 0
    private var sinceRun = 0

    private val hop = 16_000 // ~1 detik (lebih ringan)
    private val cooldown = HashMap<Int, Long>()

    /** Menjaga feed() vs close() agar interpreter tidak dipakai setelah ditutup. */
    private val lock = Any()
    @Volatile private var closed = false

    init {
        val interp = Interpreter(loadModelBuffer())
        interpreter = interp
        val inSize: Int
        val outSize: Int
        val in1d: Boolean
        val out1d: Boolean
        val outFrames: Int
        try {
            val inputShape = interp.getInputTensor(0).shape()
            val outputShape = interp.getOutputTensor(0).shape()
            require(inputShape.size in 1..2 && inputShape.isNotEmpty() && inputShape.last() > 0) {
                "Shape input YAMNet tidak valid: ${inputShape.contentToString()}"
            }
            require(inputShape.size == 1 || inputShape[0] == 1) {
                "Batch input YAMNet harus 1: ${inputShape.contentToString()}"
            }
            require(outputShape.size in 1..2 && outputShape.isNotEmpty() && outputShape.last() > 0) {
                "Shape output YAMNet tidak valid: ${outputShape.contentToString()}"
            }
            require(outputShape.size == 1 || outputShape[0] > 0) {
                "Shape output YAMNet dinamis tidak didukung: ${outputShape.contentToString()}"
            }
            require(outputShape.last() == labels.size) {
                "Jumlah kelas YAMNet (${outputShape.last()}) != label (${labels.size})"
            }
            inSize = inputShape.last()
            outSize = outputShape.last()
            in1d = inputShape.size == 1
            out1d = outputShape.size == 1
            outFrames = if (outputShape.size >= 2) outputShape[0] else 1
            inputSize = inSize
            input1d = in1d
            output1d = out1d
            inputArr = Array(1) { FloatArray(inSize) }
            outputArr = Array(outFrames) { FloatArray(outSize) }
            ring = FloatArray(inSize)
        } catch (t: Throwable) {
            runCatching { interp.close() }
            throw t
        }
        debugLog("SoundDetector") {
            "input=" + interp.getInputTensor(0).shape().contentToString() +
                " output=" + interp.getOutputTensor(0).shape().contentToString() +
                " labels=" + labels.size
        }
    }

    /**
     * Muat model tanpa menggandakan RAM: memory-map aset bila tidak
     * terkompresi; bila terkompresi, salin stream langsung ke direct buffer
     * (tanpa ByteArray heap perantara).
     */
    private fun loadModelBuffer(): ByteBuffer {
        try {
            appCtx.assets.openFd("yamnet.tflite").use { fd ->
                FileInputStream(fd.fileDescriptor).use { input ->
                    return input.channel.map(
                        FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength
                    ).order(ByteOrder.nativeOrder())
                }
            }
        } catch (e: Exception) {
            // Aset terkompresi tidak bisa di-mmap; jatuh ke salinan stream.
            debugLog("SoundDetector") { "mmap yamnet gagal, salin stream: ${e.message}" }
        }
        // Aset terkompresi tidak bisa di-mmap; salin ke berkas cache sementara
        // lalu mmap (tanpa ByteArray heap seukuran model), lalu hapus berkas.
        val tmp = try {
            File.createTempFile("yamnet", ".tflite", appCtx.cacheDir)
        } catch (t: Throwable) {
            debugLog("SoundDetector") { "gagal buat cache yamnet: ${t.message}" }
            null
        }
        if (tmp != null) {
            try {
                appCtx.assets.open("yamnet.tflite").use { input ->
                    FileOutputStream(tmp).use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                require(tmp.length() > 0L) { "yamnet.tflite kosong" }
                FileInputStream(tmp).use { input ->
                    return input.channel.map(
                        FileChannel.MapMode.READ_ONLY, 0L, tmp.length()
                    ).order(ByteOrder.nativeOrder())
                }
            } catch (t: Throwable) {
                debugLog("SoundDetector") { "salin stream yamnet gagal: ${t.message}" }
            } finally {
                runCatching { tmp.delete() }
            }
        }
        error("Tidak bisa memuat yamnet.tflite")
    }

    /**
     * Beri potongan PCM 16 kHz; kembalikan event (label, offset ms).
     * [offsetMs] adalah waktu awal potongan; event di dalam potongan
     * panjang (>1 detik) mendapat timestamp sesuai posisi sampelnya.
     */
    fun feed(samples: ShortArray, offsetMs: Long): List<Pair<String, Long>> {
        if (closed) return emptyList()
        synchronized(lock) {
            if (closed) return emptyList()
            val events = ArrayList<Pair<String, Long>>(1)
            for (i in samples.indices) {
                ring[pos] = samples[i] / 32768f
                pos = (pos + 1) % inputSize
                if (filled < inputSize) filled++
                sinceRun++
                if (sinceRun >= hop && filled >= inputSize) {
                    sinceRun = 0
                    val eventMs = offsetMs + (i + 1) * 1000L / 16_000L
                    runModel(eventMs)?.let { events += it }
                }
            }
            return events
        }
    }

    private fun runModel(offsetMs: Long): Pair<String, Long>? {
        val first = inputSize - pos
        System.arraycopy(ring, pos, inputArr[0], 0, first)
        if (pos > 0) System.arraycopy(ring, 0, inputArr[0], first, pos)
        if (input1d && output1d) {
            interpreter.run(inputArr[0], outputArr[0])
        } else if (input1d) {
            interpreter.run(inputArr[0], outputArr)
        } else if (output1d) {
            interpreter.run(inputArr, outputArr[0])
        } else {
            interpreter.run(inputArr, outputArr)
        }

        // Argmax melewati kelas yang diabaikan (Speech/Silence/…), agar
        // suara non-ucapan tetap terdeteksi meski ucapan skor tertinggi.
        var best = -1
        var bestScore = safeThreshold
        for (frame in outputArr) {
            for (i in frame.indices) {
                val score = frame[i]
                if (score >= bestScore) {
                    val raw = labels.getOrNull(i) ?: continue
                    if (ignored(raw)) continue
                    // Kelas yang masih cooldown tidak boleh menutupi bunyi lain.
                    val last = cooldown[i] ?: -10_000L
                    if (offsetMs - last < 2_500) continue
                    bestScore = score
                    best = i
                }
            }
        }
        if (best < 0) return null
        val raw = labels.getOrNull(best) ?: return null

        val label = if (!useIndonesian) {
            raw.substringBefore(',').trim().lowercase(Locale.ROOT)
        } else {
            labelsId?.getOrNull(best)?.substringBefore(',')?.trim()
                ?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
                ?: indonesian(raw)
        }
        // Cooldown per indeks kelas, bukan teks label: dua kelas berbeda yang
        // kebetulan diterjemahkan sama tetap tidak saling menekan.
        cooldown[best] = offsetMs
        return label to offsetMs
    }

    private fun ignored(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT)
        return l.startsWith("speech") ||
            l.startsWith("child speech") ||
            l.startsWith("conversation") ||
            l.startsWith("narration") ||
            l.startsWith("babbling") ||
            l.startsWith("hubbub") ||
            l.startsWith("silence") ||
            l.startsWith("inside, small room")
    }

    private fun indonesian(label: String): String {
        val l = label.lowercase(Locale.ROOT)
        MAP[l]?.let { return it }
        // Cocokkan kata kunci terpanjang dulu dengan batas kata, agar
        // "train horn" tidak cocok "rain" dan "infant" tidak cocok "fan".
        MAP_PATTERNS.firstOrNull { it.first.containsMatchIn(l) }?.let { return it.second }
        return l.substringBefore(',').trim()
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            try { interpreter.close() } catch (e: Throwable) { /* abaikan */ }
        }
    }

    companion object {
        private val MAP = mapOf(
            "breathing" to "napas",
            "breath" to "napas",
            "snoring" to "mendengkur",
            "snore" to "mendengkur",
            "wheeze" to "mengi",
            "gasp" to "tersengal",
            "sniff" to "mengendus",
            "sniffle" to "pilek",
            "hiccup" to "cegukan",
            "burp" to "sendawa",
            "chewing" to "mengunyah",
            "swallowing" to "menelan",
            "drinking" to "minum",
            "eating" to "makan",
            "gargling" to "berkumur",
            "crying" to "menangis",
            "sobbing" to "tersedu",
            "whistling" to "bersiul",
            "humming" to "bergumam",
            "screaming" to "jeritan",
            "shouting" to "teriakan",
            "whispering" to "bisikan",
            "chatter" to "obrolan",
            "crowd" to "kerumunan",
            "insect" to "serangga",
            "fart" to "kentut",
            "fan" to "kipas",
            "air conditioning" to "ac",
            "refrigerator" to "kulkas",
            "washing machine" to "mesin cuci",
            "hair dryer" to "pengering rambut",
            "toothbrush" to "sikat gigi",
            "shower" to "pancuran",
            "toilet flush" to "siram toilet",
            "sink" to "wastafel",
            "keys" to "kunci",
            "doorbell" to "bel pintu",
            "tap" to "ketukan",
            "running" to "berlari",
            "bicycle" to "sepeda",
            "airplane" to "pesawat",
            "boat" to "perahu",
            "ship" to "kapal",
            "clink" to "gemerincing",
            "shatter" to "pecahan kaca",
            "punch" to "pukulan",
            "kick" to "tendangan",
            "clap" to "tepuk",
            "rain" to "hujan",
            "raindrop" to "tetes air",
            "rain on surface" to "hujan di permukaan",
            "thunder" to "guntur",
            "thunderstorm" to "badai guntur",
            "water" to "air",
            "waterfall" to "air terjun",
            "splash, splatter" to "cipratan air",
            "drip" to "tetesan",
            "gurgling" to "gemericik",
            "wind" to "angin",
            "wind noise" to "angin",
            "applause" to "tepuk tangan",
            "clapping" to "tepuk tangan",
            "cheering" to "sorakan",
            "laughter" to "tawa",
            "giggle" to "cekikikan",
            "cough" to "batuk",
            "sneeze" to "bersin",
            "sigh" to "menghela napas",
            "dog" to "anjing",
            "bark" to "gonggongan",
            "cat" to "kucing",
            "meow" to "meongan",
            "bird" to "burung",
            "bird vocalization" to "kicau burung",
            "chirp" to "kicau",
            "footsteps" to "langkah kaki",
            "walking" to "langkah kaki",
            "door" to "pintu",
            "knock" to "ketukan",
            "slam" to "bantingan",
            "thump, thud" to "benturan",
            "bang" to "benturan keras",
            "slap, smack" to "tamparan",
            "smash" to "pecahan",
            "glass" to "kaca",
            "breaking" to "pecah",
            "gunshot" to "tembakan",
            "explosion" to "ledakan",
            "fireworks" to "kembang api",
            "siren" to "sirene",
            "horn" to "klakson",
            "bell" to "bel",
            "telephone" to "telepon",
            "ringtone" to "nada dering",
            "alarm" to "alarm",
            "clock" to "jam",
            "tick" to "detik jam",
            "music" to "musik",
            "singing" to "nyanyian",
            "musical instrument" to "alat musik",
            "guitar" to "gitar",
            "piano" to "piano",
            "drum" to "drum",
            "violin" to "biola",
            "vehicle" to "kendaraan",
            "car" to "mobil",
            "motorcycle" to "motor",
            "traffic noise" to "suara lalu lintas",
            "engine" to "mesin",
            "truck" to "truk",
            "bus" to "bus",
            "train" to "kereta",
            "aircraft" to "pesawat",
            "helicopter" to "helikopter",
            "fire" to "api",
            "crackling" to "kretek api",
            "hammer" to "palu",
            "sawing" to "menggergaji",
            "drill" to "bor",
            "vacuum" to "penyedot debu",
            "blender" to "blender",
            "frying" to "menggoreng",
            "boiling" to "mendidih",
            "kettle" to "ketel",
            "typing" to "mengetik",
            "keyboard" to "keyboard",
            "camera" to "kamera",
            "shutter" to "shutter kamera",
            "paper" to "kertas",
            "writing" to "menulis",
            "crumpling" to "meremas kertas",
            "coin" to "koin",
            "plastic" to "plastik",
            "zipper" to "ritsleting",
            "scissors" to "gunting",
            "whoosh" to "desiran",
            "beep" to "bunyi beep",
            "buzz" to "dengung",
            "hum" to "dengung",
            "static" to "statik",
            "television" to "televisi",
            "radio" to "radio"
        )
    
        /** Pola kata kunci MAP: terpanjang dulu, batas kata di kedua sisi. */
        private val MAP_PATTERNS: List<Pair<Regex, String>> =
            MAP.entries
                .sortedByDescending { it.key.length }
                .map { Regex("\\b" + Regex.escape(it.key) + "\\b") to it.value }
    }
}
