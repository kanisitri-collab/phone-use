package com.danielealbano.androidremotecontrolmcp.services.accessibility

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class AccessibilityServiceConfigTest {
    @Test
    fun `general automation never declares assistive tool status in a source overlay`() {
        val configs =
            File("src")
                .walkTopDown()
                .filter {
                    it.isFile && it.name == "accessibility_service_config.xml" &&
                        it.parentFile?.name?.matches(Regex("xml(?:-.+)?")) == true
                }.toList()
        assertTrue(configs.isNotEmpty(), "Expected the main accessibility service configuration")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        configs.forEach { config ->
            val declaration = factory.newDocumentBuilder().parse(config).documentElement
            assertEquals(
                "false",
                declaration.getAttributeNS("http://schemas.android.com/apk/res/android", "isAccessibilityTool"),
                "General automation must not claim assistive status: ${config.path}",
            )
        }
    }
}
