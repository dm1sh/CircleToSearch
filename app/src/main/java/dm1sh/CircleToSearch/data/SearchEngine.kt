/*
 *
 *  * Copyright (C) 2025 AKS-Labs (original author)
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * This program is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU General Public License
 *  * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 */

package dm1sh.CircleToSearch.data

sealed class SearchEngine(val displayName: String, val supportsDirectUpload: Boolean) {
    // The picture is posted straight to the engine's own upload endpoint from its WebView.
    object Google : SearchEngine("Google", supportsDirectUpload = true)
    object Bing : SearchEngine("Bing", supportsDirectUpload = true)
    // Yandex needs a server-side upload (its API returns a cbir_id); see ImageSearchUploader.
    object Yandex : SearchEngine("Yandex", supportsDirectUpload = false)
    object TinEye : SearchEngine("TinEye", supportsDirectUpload = true)

    companion object {
        fun values(): List<SearchEngine> = listOf(Google, Bing, Yandex, TinEye)
    }
    
    val name: String get() = displayName
}

val SearchEngine.isDirectUpload: Boolean
    get() = supportsDirectUpload
