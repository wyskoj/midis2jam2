/*
 * Copyright (C) 2025 Jacob Wysko
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see https://www.gnu.org/licenses/.
 */
package org.wysko.midis2jam2.world.background

import Platform
import com.jme3.asset.AssetLoadException
import com.jme3.asset.AssetNotFoundException
import com.jme3.asset.plugins.FileLocator
import com.jme3.math.ColorRGBA
import com.jme3.scene.Spatial
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.domain.settings.AppSettings.BackgroundSettings
import org.wysko.midis2jam2.starter.configuration.BACKGROUND_IMAGES_FOLDER
import org.wysko.midis2jam2.util.logger

class BackgroundController(
    val context: PerformanceManager,
    val settings: BackgroundSettings,
    val platform: Platform,
    val onError: (message: String, cause: Throwable) -> Unit
) {
    val child: Spatial?

    init {
        if (platform == Platform.Desktop) {
            context.app.assetManager.registerLocator(BACKGROUND_IMAGES_FOLDER.absolutePath, FileLocator::class.java)
        }
        child = loadBackgroundChild()?.also { context.root.attachChild(it) }
        if (settings.type == BackgroundSettings.BackgroundType.Color) {
            setBackgroundColor(ColorRGBA().fromIntARGB(settings.color))
        }
    }

    fun setBackgroundColor(color: ColorRGBA) {
        context.app.viewPort.backgroundColor = color
        child?.cullHint = Spatial.CullHint.Always // setting a background color hides any previously defined child
    }

    fun loadBackgroundChild(): Spatial? {
        try {
            return when (settings.type) {
                BackgroundSettings.BackgroundType.Default -> BackgroundFactory.Default(context.app.assetManager).create()
                BackgroundSettings.BackgroundType.CubeMap -> BackgroundFactory.CubeMap(context.app.assetManager, settings).create()
                BackgroundSettings.BackgroundType.Color -> null
            }
        } catch (e: BackgroundImageMissingException) {
            return handleFallback(e.message ?: "Not all cubemap background images have been assigned.", e)
        } catch (e: BackgroundImageFormatException) {
            return handleFallback(e.message ?: "There was an error loading the images for the background.", e)
        } catch (e: IllegalArgumentException) {
            return handleFallback(
                when (e.message) {
                    "Image width and height must be the same" -> "The background images must be square."
                    else -> e.message ?: "There was an error loading the images for the background."
                },
                e,
            )
        } catch (e: AssetNotFoundException) {
            return handleFallback(
                "One or more background images could not be found. Please check your background settings.",
                e,
            )
        } catch (e: AssetLoadException) {
            return handleFallback(
                "There was an error loading the background images. Did you remember to assign them in the settings?",
                e,
            )
        }
    }

    private fun handleFallback(message: String, cause: Throwable): Spatial {
        logger().warn(message)
        onError(message, cause)
        return BackgroundFactory.Default(context.app.assetManager).create()
    }
}
