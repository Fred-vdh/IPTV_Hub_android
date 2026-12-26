package com.iptvhub.tv.util

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

object TvSearchHelper {

    @Volatile
    var lastEditExitTimeMs: Long = 0L
        private set

    fun isEditing(editText: EditText): Boolean = editText.isCursorVisible

    /**
     * Recherche la vue suivante selon la direction en tenant compte de nextFocus*Id explicites ou de focusSearch.
     */
    fun navigateDirection(view: View, direction: Int): Boolean {
        val explicitId = when (direction) {
            View.FOCUS_UP -> view.nextFocusUpId
            View.FOCUS_DOWN -> view.nextFocusDownId
            View.FOCUS_LEFT -> view.nextFocusLeftId
            View.FOCUS_RIGHT -> view.nextFocusRightId
            else -> View.NO_ID
        }
        if (explicitId != View.NO_ID) {
            val root = view.rootView
            val target = root?.findViewById<View>(explicitId)
            if (target != null && target.isFocusable && target.isEnabled && target.isShown && target.requestFocus()) {
                return true
            }
        }
        val next = view.focusSearch(direction)
        if (next != null && next != view && next.isShown && next.requestFocus()) {
            return true
        }
        return false
    }

    /**
     * Configure un champ EditText pour le mode Android TV / Télécommande :
     * 1. Empêche l'ouverture automatique du clavier virtuel au simple passage de focus D-Pad.
     * 2. Curseur masqué tant qu'on n'est pas en mode édition.
     * 3. Permet de sortir du champ avec les flèches Haut/Bas/Gauche/Droite sans coincer le curseur.
     * 4. Ouvre le clavier uniquement lorsque l'utilisateur appuie explicitement sur la touche OK / Entrée (ou clic/tap).
     * 5. Ferme le clavier et exécute l'action de recherche lors de l'appui sur 'Search' ou 'Done' sur le clavier.
     */
    fun setupTvSearchField(
        editText: EditText,
        customKeyHandler: ((View, Int, KeyEvent) -> Boolean)? = null,
        onSearchAction: ((String) -> Unit)? = null
    ) {
        setupTvInputFieldInternal(
            editText = editText,
            customKeyHandler = customKeyHandler,
            onConfirmAction = onSearchAction
        )
    }

    /**
     * Configure un champ de saisie TV générique (ex: dialogue de création/renommage de liste).
     */
    fun setupTvInputField(
        editText: EditText,
        customKeyHandler: ((View, Int, KeyEvent) -> Boolean)? = null,
        onConfirmAction: ((String) -> Unit)? = null
    ) {
        setupTvInputFieldInternal(
            editText = editText,
            customKeyHandler = customKeyHandler,
            onConfirmAction = onConfirmAction
        )
    }

    private fun setupTvInputFieldInternal(
        editText: EditText,
        customKeyHandler: ((View, Int, KeyEvent) -> Boolean)? = null,
        onConfirmAction: ((String) -> Unit)? = null
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            editText.showSoftInputOnFocus = false
        }
        editText.isCursorVisible = false
        editText.isFocusable = true
        editText.isFocusableInTouchMode = true

        var isEditingMode = false

        val enterEditMode = {
            isEditingMode = true
            editText.isFocusableInTouchMode = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                editText.showSoftInputOnFocus = true
            }
            editText.isCursorVisible = true
            editText.requestFocus()
            editText.setSelection(editText.text?.length ?: 0)
            showKeyboard(editText)
        }

        val exitEditMode = {
            if (isEditingMode) {
                lastEditExitTimeMs = System.currentTimeMillis()
            }
            isEditingMode = false
            editText.isCursorVisible = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                editText.showSoftInputOnFocus = false
            }
            hideKeyboard(editText)
        }

        val updateParentFocus = { hasFocus: Boolean ->
            val parent = editText.parent as? View
            // Ne marquer le parent que s'il s'agit d'un conteneur dédié au champ de recherche
            if (parent != null && parent.id == com.iptvhub.tv.R.id.layoutSearchInputContainer) {
                parent.isActivated = hasFocus
                parent.isSelected = hasFocus
            }
        }
        updateParentFocus(editText.hasFocus())

        editText.setOnFocusChangeListener { _, hasFocus ->
            updateParentFocus(hasFocus)
            if (!hasFocus) {
                exitEditMode()
            }
        }

        // Clic / Tap souris : entrer en mode édition et ouvrir le clavier
        editText.setOnClickListener {
            enterEditMode()
        }

        // Interception de BACK avant le clavier virtuel (IME) sur Fire OS / Android TV
        if (editText is TvSearchEditText) {
            editText.onBackPreImeListener = { event ->
                if (isEditingMode) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        exitEditMode()
                        editText.post { editText.requestFocus() }
                    }
                    true
                } else if (System.currentTimeMillis() - lastEditExitTimeMs < 400) {
                    // Absorber l'ACTION_UP du BACK qui vient de fermer le clavier
                    editText.post { editText.requestFocus() }
                    true
                } else {
                    false
                }
            }
        }

        // Interception des touches télécommande
        editText.setOnKeyListener { view, keyCode, event ->
            // En mode édition, laisser d'abord le curseur se déplacer dans le texte sur GAUCHE/DROITE
            val canMoveCaret = isEditingMode && when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> (editText.text?.length ?: 0) > 0 && editText.selectionStart > 0
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val len = editText.text?.length ?: 0
                    len > 0 && editText.selectionEnd < len
                }
                else -> false
            }
            if (canMoveCaret) {
                return@setOnKeyListener false
            }

            if (customKeyHandler?.invoke(view, keyCode, event) == true) {
                if (isEditingMode && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                        keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    exitEditMode()
                }
                return@setOnKeyListener true
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (!isEditingMode) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            enterEditMode()
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            navigateDirection(view, View.FOCUS_UP)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            navigateDirection(view, View.FOCUS_DOWN)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            navigateDirection(view, View.FOCUS_LEFT)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            navigateDirection(view, View.FOCUS_RIGHT)
                            return@setOnKeyListener true
                        }
                    }
                } else {
                    // En mode édition (clavier ou curseur actif)
                    when (keyCode) {
                        KeyEvent.KEYCODE_BACK -> {
                            exitEditMode()
                            editText.post { editText.requestFocus() }
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            exitEditMode()
                            navigateDirection(view, View.FOCUS_DOWN)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            exitEditMode()
                            navigateDirection(view, View.FOCUS_UP)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            exitEditMode()
                            navigateDirection(view, View.FOCUS_LEFT)
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            exitEditMode()
                            navigateDirection(view, View.FOCUS_RIGHT)
                            return@setOnKeyListener true
                        }
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                when (keyCode) {
                    KeyEvent.KEYCODE_BACK -> {
                        if (isEditingMode || System.currentTimeMillis() - lastEditExitTimeMs < 450) {
                            exitEditMode()
                            editText.post { editText.requestFocus() }
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        return@setOnKeyListener true
                    }
                }
            }
            false
        }

        // Action IME (Recherche / OK / Done sur clavier virtuel)
        editText.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                exitEditMode()
                editText.post { editText.requestFocus() }
                onConfirmAction?.invoke(editText.text?.toString().orEmpty().trim())
                return@setOnEditorActionListener true
            }
            false
        }
    }

    fun showKeyboard(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && view is EditText) {
            view.showSoftInputOnFocus = true
        }
        view.isFocusableInTouchMode = true
        view.requestFocus()
        view.post {
            val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return@post
            imm.restartInput(view)
            val shown = imm.showSoftInput(view, 0)
            if (!shown) {
                @Suppress("DEPRECATION")
                imm.showSoftInput(view, InputMethodManager.SHOW_FORCED)
            }
        }
    }

    fun hideKeyboard(view: View) {
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }
}
