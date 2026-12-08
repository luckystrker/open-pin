package com.openpin.ble

import android.app.Activity
import androidx.test.runner.AndroidJUnitRunner
import android.graphics.Rect
import android.os.Bundle
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo
import org.xmlpull.v1.XmlSerializer
import java.io.StringWriter

class HierarchyRunner : AndroidJUnitRunner() {
    private var hierarchyOnly = false

    override fun onCreate(arguments: Bundle) {
        hierarchyOnly = arguments.getString("hierarchy") == "true"
        super.onCreate(arguments)
    }

    override fun onStart() {
        if (!hierarchyOnly) {
            super.onStart()
            return
        }
        val result = Bundle()
        try {
            val automation = uiAutomation
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            var root = automation.rootInActiveWindow
            val deadline = android.os.SystemClock.uptimeMillis() + 5000
            while (root == null && android.os.SystemClock.uptimeMillis() < deadline) {
                android.os.SystemClock.sleep(50)
                root = automation.rootInActiveWindow
            }
            checkNotNull(root) { "No active window" }
            val output = StringWriter()
            val xml = Xml.newSerializer()
            xml.setOutput(output)
            xml.startTag(null, "hierarchy")
            writeNode(xml, root)
            xml.endTag(null, "hierarchy")
            xml.flush()
            result.putString("hierarchy", output.toString())
            finish(Activity.RESULT_OK, result)
        } catch (e: Exception) {
            result.putString("error", e.toString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun writeNode(xml: XmlSerializer, node: AccessibilityNodeInfo) {
        if (!node.isVisibleToUser) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        xml.startTag(null, "node")
        xml.attribute(null, "resource-id", node.viewIdResourceName.orEmpty())
        xml.attribute(null, "text", node.text?.toString().orEmpty())
        xml.attribute(null, "checked", node.isChecked.toString())
        xml.attribute(null, "bounds", "[${rect.left},${rect.top}][${rect.right},${rect.bottom}]")
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { writeNode(xml, it) }
        }
        xml.endTag(null, "node")
    }
}
