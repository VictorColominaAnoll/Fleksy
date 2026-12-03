package dev.tecla.keyboard

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import dev.tecla.engine.Language

/** Setup and settings: enable the keyboard, choose it, and change the options. */
class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, pad, pad, pad)
        }

        content.addView(title("Tecla"))
        content.addView(text("Un teclado con gestos y autocorrección que funciona sin conexión."))

        content.addView(header("1. Activar"))
        status = text("")
        content.addView(status)
        content.addView(button("Activar el teclado en Ajustes") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        content.addView(button("Elegir Tecla como teclado") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })

        content.addView(header("2. Probar"))
        content.addView(EditText(this).apply {
            hint = "Escribe aquí para probar"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
        })
        content.addView(text(
            "Gestos:\n" +
                "• Deslizar → : espacio (y corrige la palabra)\n" +
                "• Deslizar → dos veces: punto\n" +
                "• Deslizar ← : borrar la palabra (mantén para seguir borrando)\n" +
                "• Deslizar ↓ / ↑ : siguiente / anterior sugerencia\n" +
                "• Deslizar ↑ sobre lo que escribiste: añadirlo al diccionario\n" +
                "• Deslizar ↓ / ↑ tras un signo: cambiarlo (. , ? ! : ;)\n" +
                "• Deslizar ← / → sobre la barra espaciadora: cambiar de idioma\n" +
                "• Mantener una tecla: acentos (á, à, ç, ñ, l·l…); mantener «.»: más signos\n" +
                "• ••• arriba a la izquierda: estos ajustes"
        ))

        content.addView(header("Idiomas"))
        for (language in Language.entries) {
            content.addView(CheckBox(this).apply {
                text = language.displayName
                isChecked = prefs.isLanguageEnabled(language)
                setOnCheckedChangeListener { box, checked ->
                    prefs.setLanguageEnabled(language, checked)
                    if (Language.entries.none { prefs.isLanguageEnabled(it) }) {
                        // At least one language must stay enabled.
                        prefs.setLanguageEnabled(language, true)
                        box.isChecked = true
                    }
                }
            })
        }
        content.addView(text("Desliza sobre la barra espaciadora para cambiar entre los idiomas activados."))

        content.addView(header("Opciones"))
        content.addView(checkBox("Autocorrección", prefs.autocorrect) { prefs.autocorrect = it })
        content.addView(checkBox("Mayúscula automática al empezar frase", prefs.autoCapitalize) { prefs.autoCapitalize = it })
        content.addView(checkBox("Vibrar al pulsar", prefs.vibrate) { prefs.vibrate = it })
        content.addView(checkBox("Sonido al pulsar", prefs.sound) { prefs.sound = it })

        content.addView(header("Tamaño del teclado"))
        content.addView(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            for (size in KeyboardSize.entries) {
                addView(RadioButton(this@SetupActivity).apply {
                    id = View.generateViewId()
                    text = size.label
                    isChecked = prefs.size == size
                    setOnCheckedChangeListener { _, checked -> if (checked) prefs.size = size }
                })
            }
        })

        content.addView(header("Tema"))
        content.addView(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            for (mode in ThemeMode.entries) {
                addView(RadioButton(this@SetupActivity).apply {
                    id = View.generateViewId()
                    text = mode.label
                    isChecked = prefs.theme == mode
                    setOnCheckedChangeListener { _, checked -> if (checked) prefs.theme = mode }
                })
            }
        })

        val scroll = ScrollView(this).apply {
            addView(content)
            // Android 15+ draws edge to edge: keep the content out of the status/navigation bars.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateStatus() // the input method picker is a dialog over this activity
    }

    private fun updateStatus() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        val selected = current.startsWith("$packageName/")
        status.text = when {
            selected -> "✅ Tecla está activado y es tu teclado actual."
            enabled -> "☑️ Activado. Ahora elígelo como teclado actual."
            else -> "⚠️ Todavía no está activado."
        }
    }

    // --- Small UI helpers -------------------------------------------------------------------------

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun title(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        setPadding(0, 0, 0, dp(8))
    }

    private fun header(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setPadding(0, dp(24), 0, dp(8))
    }

    private fun text(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun checkBox(s: String, checked: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = s
        isChecked = checked
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }
}
