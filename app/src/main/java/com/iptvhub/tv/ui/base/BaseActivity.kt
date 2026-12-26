package com.iptvhub.tv.ui.base

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.iptvhub.tv.util.LocaleHelper

abstract class BaseActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }
}
