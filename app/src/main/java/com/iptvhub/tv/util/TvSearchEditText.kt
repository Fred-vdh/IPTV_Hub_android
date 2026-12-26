package com.iptvhub.tv.util

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import androidx.appcompat.widget.AppCompatEditText

/**
 * EditText adapté Android TV / Fire TV :
 * Intercepte KEYCODE_BACK avant l'IME (onKeyPreIme) afin de fermer le clavier virtuel
 * proprement sans laisser l'événement fuir vers l'Activity ou déplacer le focus.
 */
class TvSearchEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    var onBackPreImeListener: ((KeyEvent) -> Boolean)? = null

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event != null) {
            if (onBackPreImeListener?.invoke(event) == true) {
                return true
            }
        }
        return super.onKeyPreIme(keyCode, event)
    }
}
