package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.MainActivity
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class SearchActivity : MainActivity() {
    override val isExportedEntry: Boolean get() = true
}
