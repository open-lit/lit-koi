package com.openlit.litkoi.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.openlit.litkoi.core.designsystem.theme.LitControlStyle
import com.openlit.litkoi.core.designsystem.theme.LitListStyle
import com.openlit.litkoi.core.designsystem.theme.LitLook
import com.openlit.litkoi.core.designsystem.theme.LitPaletteStyle
import com.openlit.litkoi.data.AppContainer
import com.openlit.litkoi.data.settings.AppearanceController
import com.openlit.litkoi.model.AppearanceUiState
import com.openlit.litkoi.model.NameMode
import com.openlit.litkoi.model.ThemeMode
import kotlinx.coroutines.flow.StateFlow

class AppearanceViewModel(
    private val controller: AppearanceController,
) : ViewModel() {

    val ui: StateFlow<AppearanceUiState> = controller.ui

    fun onSystemDark(dark: Boolean) = controller.onSystemDark(dark)

    fun setThemeMode(mode: ThemeMode) = controller.setThemeMode(mode)

    fun setDynamicColor(on: Boolean) = controller.setDynamicColor(on)

    fun setThemeSeed(argb: Long) = controller.setThemeSeed(argb)

    fun setGlass(on: Boolean) = controller.setGlass(on)

    fun setThemeLook(look: LitLook) = controller.setThemeLook(look)

    fun setPaletteStyle(style: LitPaletteStyle) = controller.setPaletteStyle(style)

    fun setListStyle(style: LitListStyle) = controller.setListStyle(style)

    fun setControlStyle(style: LitControlStyle) = controller.setControlStyle(style)

    fun setNameMode(mode: NameMode) = controller.setNameMode(mode)

    fun setNickname(value: String) = controller.setNickname(value)

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AppearanceViewModel(container.appearance) as T
        }
    }
}
