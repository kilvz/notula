package id.notula.app.stt

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Deteksi bunyi non-ucapan memakai YAMNet (AudioSet, 521 kelas) via LiteRT (TensorFlow Lite successor, same API).
 * Berjalan on-device; keluaran dipetakan ke istilah Indonesia.
 */
class SoundDetector(
    context: Context,
    private val threshold: Float = 0.35f,
    /** Bahasa label: "id" = Indonesia, selain itu label AudioSet Inggris. */
    private val labelLang: String = "en"
) : Closeable {

    private val labels: List<String> = context.assets.open("yamnet_labels.txt")
        .bufferedReader().use { it.readLines() }.map { it.trim() }

    private val labelsId: List<String>? = runCatching {
        val id = context.assets.open("yamnet_labels_id.txt")
            .bufferedReader().use { it.readLines() }.map { it.trim() }
        if (id.size == labels.size) {
            val fixes = mapOf(
                "speech" to "suara",
                "child speech, kid speaking" to "suara anak",
                "speech synthesizer" to "suara sintetis",
                "babbling" to "mengoceh",
                "bellow" to "raungan"
            )
            id.mapIndexed { i, v ->
                fixes[labels[i].lowercase()] ?: v
            }
        } else null
    }.getOrNull()

    private val interpreter: Interpreter
    private val inputSize: Int
    private val scores: FloatArray
    private val inputArr: Array<FloatArray>
    private val outputArr: Array<FloatArray>
    private val ring: FloatArray
    private var pos = 0
    private var filled = 0
    private var sinceRun = 0

    private val hop = 16_000 // ~1 detik (lebih ringan)
    private val cooldown = HashMap<String, Long>()

    init {
        val bytes = context.assets.open("yamnet.tflite").use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes)
        buffer.rewind()
        interpreter = Interpreter(buffer)
        inputSize = interpreter.getInputTensor(0).shape().last()
        val outputShape = interpreter.getOutputTensor(0).shape()
        scores = FloatArray(outputShape.last())
        inputArr = Array(1) { FloatArray(inputSize) }
        outputArr = Array(1) { FloatArray(scores.size) }
        ring = FloatArray(inputSize)
        android.util.Log.d(
            "SoundDetector",
            "input=" + interpreter.getInputTensor(0).shape().contentToString() +
                " output=" + outputShape.contentToString() + " labels=" + labels.size
        )
    }

    /** Forget buffered PCM/cooldowns at a timeline discontinuity or seek. */
    fun reset() {
        ring.fill(0f)
        pos = 0
        filled = 0
        sinceRun = 0
        cooldown.clear()
    }

    /** Beri potongan PCM 16 kHz; kembalikan event (label, offset ms). */
    fun feed(samples: ShortArray, offsetMs: Long): List<Pair<String, Long>> {
        val events = ArrayList<Pair<String, Long>>(1)
        for (s in samples) {
            ring[pos] = s / 32768f
            pos = (pos + 1) % inputSize
            if (filled < inputSize) filled++
            sinceRun++
            if (sinceRun >= hop && filled >= inputSize) {
                sinceRun = 0
                runModel(offsetMs)?.let { events += it }
            }
        }
        return events
    }

    private fun runModel(offsetMs: Long): Pair<String, Long>? {
        for (i in 0 until inputSize) inputArr[0][i] = ring[(pos + i) % inputSize]
        interpreter.run(inputArr, outputArr)
        val scores = outputArr[0]

        var best = -1
        var bestScore = 0f
        for (i in scores.indices) {
            if (scores[i] > bestScore) {
                bestScore = scores[i]
                best = i
            }
        }
        if (best < 0 || bestScore < threshold) return null
        val raw = labels.getOrNull(best) ?: return null
        if (ignored(raw)) return null

        val label = if (labelLang != "id") {
            raw.substringBefore(',').trim().lowercase()
        } else {
            labelsId?.getOrNull(best)?.lowercase()?.takeIf { it.isNotBlank() }
                ?: indonesian(raw)
        }
        val last = cooldown[label] ?: -10_000L
        if (offsetMs - last < 2_500) return null
        cooldown[label] = offsetMs
        return label to offsetMs
    }

    private fun ignored(label: String): Boolean {
        val l = label.lowercase()
        return l.startsWith("speech") ||
            l.startsWith("child speech") ||
            l.startsWith("conversation") ||
            l.startsWith("narration") ||
            l.startsWith("babbling") ||
            l.startsWith("hubbub") ||
            l.startsWith("silence") ||
            l.startsWith("inside, small room") ||
            l == "speech synthesizer"
    }

    private fun indonesian(label: String): String {
        val l = label.lowercase()
        MAP[l]?.let { return it }
        // coba cocokkan kata kunci
        MAP.entries.firstOrNull { l.contains(it.key) }?.let { return it.value }
        return l
    }

    override fun close() {
        try { interpreter.close() } catch (_: Throwable) {}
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
            "air conditioning" to "AC",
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
    }
}
