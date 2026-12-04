package id.notula.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import id.notula.app.R

data class FontChoice(
    val id: String,
    val title: String,
    val hint: String
)

object Fonts {

    val choices = listOf(
        FontChoice("system", "Sistem", "Sans bawaan Android"),
        FontChoice("inter", "Inter", "Netral & sangat mudah dibaca"),
        FontChoice("poppins", "Poppins", "Geometris, ramah"),
        FontChoice("plusjakarta", "Plus Jakarta", "Karya desainer Jakarta"),
        FontChoice("spacegrotesk", "Space Grotesk", "Teknis, modern"),
        FontChoice("lexend", "Lexend", "Dioptimalkan untuk membaca"),
        FontChoice("rubik", "Rubik", "Sedikit membulat"),
        FontChoice("nunito", "Nunito", "Lembut & santai"),
        FontChoice("quicksand", "Quicksand", "Ringan, bulat"),
        FontChoice("mono", "JetBrains Mono", "Monospace untuk kode"),
        FontChoice("lora", "Lora", "Serif klasik"),
        FontChoice("merriweather", "Merriweather", "Serif nyaman dibaca"),
        FontChoice("playfair", "Playfair Display", "Serif elegan"),
        FontChoice("caveat", "Caveat", "Tulisan tangan")
    )

    private val weights = listOf(300, 400, 500, 600, 700)

    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun variable(res: Int): FontFamily = FontFamily(
        *weights.map { w ->
            Font(
                resId = res,
                weight = FontWeight(w),
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(w))
            )
        }.toTypedArray()
    )

    private val cache = HashMap<String, FontFamily>()

    fun family(id: String): FontFamily = cache.getOrPut(id) {
        when (id) {
            "system" -> FontFamily.Default
            "inter" -> variable(R.font.inter)
            "poppins" -> FontFamily(
                Font(R.font.poppins_regular, FontWeight.Normal),
                Font(R.font.poppins_semibold, FontWeight.SemiBold),
                Font(R.font.poppins_semibold, FontWeight.Bold),
                Font(R.font.poppins_regular, FontWeight.Light),
                Font(R.font.poppins_regular, FontWeight.Medium)
            )
            "plusjakarta" -> variable(R.font.plus_jakarta_sans)
            "spacegrotesk" -> variable(R.font.space_grotesk)
            "lexend" -> variable(R.font.lexend)
            "rubik" -> variable(R.font.rubik)
            "nunito" -> variable(R.font.nunito)
            "quicksand" -> variable(R.font.quicksand)
            "mono" -> variable(R.font.jetbrains_mono)
            "lora" -> variable(R.font.lora)
            "merriweather" -> variable(R.font.merriweather)
            "playfair" -> variable(R.font.playfair_display)
            "caveat" -> variable(R.font.caveat)
            else -> FontFamily.Default
        }
    }

    fun resId(id: String): Int? = when (id) {
        "inter" -> R.font.inter
        "poppins" -> R.font.poppins_regular
        "plusjakarta" -> R.font.plus_jakarta_sans
        "spacegrotesk" -> R.font.space_grotesk
        "lexend" -> R.font.lexend
        "rubik" -> R.font.rubik
        "nunito" -> R.font.nunito
        "quicksand" -> R.font.quicksand
        "mono" -> R.font.jetbrains_mono
        "lora" -> R.font.lora
        "merriweather" -> R.font.merriweather
        "playfair" -> R.font.playfair_display
        "caveat" -> R.font.caveat
        else -> null
    }

    @Composable
    fun titleOf(id: String): String = choices.firstOrNull { it.id == id }?.title ?: "Inter"
}
