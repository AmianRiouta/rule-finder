package io.github.amianriouta.rulefinder.admin

import org.assertj.core.api.Assertions.assertThat
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.extension
import kotlin.io.path.readText

/** Every visible text of the admin interface comes from the message bundles, in both languages. */
class AdminTextsTest {
    private val resources = Path.of("src/main/resources")

    private fun bundle(name: String): Properties =
        Properties().apply { Files.newBufferedReader(resources.resolve("i18n/$name")).use { load(it) } }

    private fun templates(): List<Path> =
        Files.walk(resources.resolve("templates/admin")).use { paths -> paths.filter { it.extension == "html" }.toList() }

    @Test
    fun `both bundles have the same keys, none empty`() {
        val english = bundle("messages.properties")
        val french = bundle("messages_fr.properties")
        assertThat(english.stringPropertyNames()).isNotEmpty().isEqualTo(french.stringPropertyNames())
        (english.values + french.values).forEach { assertThat(it.toString()).isNotBlank() }
    }

    @Test
    fun `every message used by a template exists`() {
        val keys = bundle("messages.properties").stringPropertyNames()
        val used =
            templates().flatMap { template ->
                Regex("#\\{([a-zA-Z0-9_.-]+)").findAll(template.readText()).map { it.groupValues[1] }.toList()
            }
        assertThat(used).isNotEmpty()
        assertThat(keys).containsAll(used)
    }

    @Test
    fun `templates contain no hard-coded text and never render unescaped text`() {
        val visibleAttributes = listOf("title", "placeholder", "alt", "aria-label", "label")
        templates().forEach { template ->
            val source = template.readText()
            assertThat(source).describedAs("$template uses th:utext").doesNotContain("th:utext")
            val document = Jsoup.parse(source, "", Parser.xmlParser())
            document.allElements.forEach { element ->
                val texts = element.textNodes().map(TextNode::text).filter { it.isNotBlank() }
                assertThat(texts).describedAs("hard-coded text in <${element.tagName()}> of $template").isEmpty()
                visibleAttributes.forEach { attribute ->
                    assertThat(element.hasAttr(attribute))
                        .describedAs("hard-coded $attribute in <${element.tagName()}> of $template")
                        .isFalse()
                }
                if (element.tagName() == "input" && element.attr("type") in setOf("submit", "button")) {
                    assertThat(element.hasAttr("value")).describedAs("hard-coded button value in $template").isFalse()
                }
            }
        }
    }
}
