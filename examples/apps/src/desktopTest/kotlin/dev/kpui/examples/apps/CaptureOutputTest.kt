package dev.kpui.examples.apps

import dev.kpui.examples.apps.camera.CaptureOutput
import dev.kpui.examples.apps.camera.OutputPlace
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where the camera writes a photo that another app asked for. The camera's rights are more
 * than that app's, so the place has to be one the app could have written itself.
 */
class CaptureOutputTest {
    @Test
    fun theAskingAppsOwnFileIsWritten() {
        assertTrue(CaptureOutput("content", OutputPlace.Asker).allowed)
    }

    @Test
    fun aPathOfTheFileSystemIsNeverWritten() {
        for (scheme in listOf("file", "FILE", "android.resource", "http", "", null)) {
            for (place in OutputPlace.entries) {
                assertFalse(CaptureOutput(scheme, place, askerMayWrite = true, madeByAsker = true, empty = true).allowed, "$scheme, $place")
            }
            assertFalse(CaptureOutput(scheme, OutputPlace.ThisApp, fromThisApp = true).allowed, "$scheme from this app")
        }
    }

    @Test
    fun thisAppsOwnPlacesAreForThisAppOnly() {
        assertFalse(CaptureOutput("content", OutputPlace.ThisApp).allowed)
        assertFalse(CaptureOutput("content", OutputPlace.ThisApp, askerMayWrite = true, madeByAsker = true, empty = true).allowed)
        assertTrue(CaptureOutput("content", OutputPlace.ThisApp, fromThisApp = true).allowed)
    }

    @Test
    fun aPhotoOfTheLibraryIsNotWrittenOver() {
        assertFalse(CaptureOutput("content", OutputPlace.Library).allowed, "somebody's photo")
        assertTrue(CaptureOutput("content", OutputPlace.Library, askerMayWrite = true).allowed, "one the user let the app change")
        assertTrue(CaptureOutput("content", OutputPlace.Library, madeByAsker = true).allowed, "the app's own item")
        assertTrue(CaptureOutput("content", OutputPlace.Library, empty = true).allowed, "an item made for this photo")
    }

    @Test
    fun anotherPlaceOnlyWhereTheAskingAppMayWriteItself() {
        assertFalse(CaptureOutput("content", OutputPlace.Other).allowed, "a folder the user picked for this app")
        assertFalse(CaptureOutput("content", OutputPlace.Other, madeByAsker = true, empty = true).allowed)
        assertTrue(CaptureOutput("content", OutputPlace.Other, askerMayWrite = true).allowed, "a file the user picked for the asking app")
    }
}
