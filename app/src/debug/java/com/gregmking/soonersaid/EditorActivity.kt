package com.gregmking.soonersaid

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout

/** Device test fixture. Both empty fields deliberately have View.NO_ID. */
class EditorActivity : Activity() {
    val first by lazy { EditText(this) }
    val second by lazy { EditText(this) }
    val password by lazy { EditText(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        password.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(first)
            addView(second)
            addView(password)
        })
    }
}
