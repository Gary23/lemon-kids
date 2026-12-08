package com.lemonkids.kidreward.navigation

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element

class KidRewardLandscapeOrientationTest {
    @Test
    fun mainAndRestartActivitiesAreLockedToLandscape() {
        val androidNamespace = "http://schemas.android.com/apk/res/android"
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = document.getElementsByTagName("activity")
        val activityElements = (0 until activities.length).map { activities.item(it) as Element }

        val mainActivity = activityElements.firstOrNull {
            it.getAttributeNS(androidNamespace, "name") == ".MainActivity"
        }
        val restartActivity = activityElements.firstOrNull {
            it.getAttributeNS(androidNamespace, "name") == ".feature.local.LocalRestartActivity"
        }

        assertNotNull(mainActivity)
        assertNotNull(restartActivity)
        assertEquals("landscape", mainActivity!!.getAttributeNS(androidNamespace, "screenOrientation"))
        assertEquals("landscape", restartActivity!!.getAttributeNS(androidNamespace, "screenOrientation"))
    }
}
