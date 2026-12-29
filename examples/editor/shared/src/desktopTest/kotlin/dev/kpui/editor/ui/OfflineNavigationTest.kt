package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Go to declaration, quick documentation and find usages in a project no language server runs for. */
class OfflineNavigationTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val app = "/work/kpui/src/main/App.kt"
    private val camera = "/work/kpui/src/main/MapCamera.kt"
    private val appText = "fun main() {\n    val camera = MapCamera()\n    camera.move(2)\n    helper()\n}\n\n// Does nothing yet.\nfun helper() {}\n"

    private fun project() = MemoryFs(
        app to appText,
        camera to "package demo\n\n/** A camera over the map. */\nclass MapCamera {\n    /**\n     * Moves the camera [by] steps.\n     *\n     * Negative steps go back.\n     */\n    fun move(by: Int) {}\n}\n",
        "/work/kpui/src/main/Other.kt" to "class Other {\n    fun move(by: Int) {}\n}\n",
        "/work/kpui/README.md" to "# kpui\n\nCall move to move.\n",
    )

    private fun open(ide: IdeView, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(1100, 700, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(app)
        settle(window)
        return window
    }

    private fun settle(window: HeadlessWindow) {
        repeat(12) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(3)
        }
    }

    private fun caretOn(ide: IdeView, piece: String, nth: Int = 0): CodeView {
        val code = ide.activeEditor!!.code
        val text = code.document.rope.toString()
        var at = -1
        repeat(nth + 1) { at = text.indexOf(piece, at + 1) }
        code.document.setCaret(at + 1)
        code.refresh()
        return code
    }

    @Test
    fun ctrlBGoesToADeclarationInAnotherFileAndBackComesBack() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        // With the keys, as a person does: a click into the name, then Ctrl+B.
        window.clickText("    val camera = MapCamera()")
        caretOn(ide, "MapCamera")
        window.window.keyDown("b", Modifiers(control = true))
        settle(window)
        assertEquals(camera, ide.files.activePath)
        assertTrue(window.shows("Ln 4, Col 7 · 12 lines"), "on the name of the class")
        assertTrue(ide.goBack())
        settle(window)
        assertEquals(app, ide.files.activePath)
    }

    @Test
    fun ctrlBInTheSameFileMovesTheCaretAndSaysWhenItIsThere() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "helper")
        code.goToDeclaration()
        settle(window)
        assertEquals(app, ide.files.activePath)
        assertEquals(appText.indexOf("fun helper") + 4, code.document.primary.head)
        code.goToDeclaration()
        settle(window)
        assertTrue(window.shows("helper is declared here"))
        // A name nothing declares, and a keyword.
        caretOn(ide, "camera.move").goToDeclaration()
        settle(window)
        assertTrue(window.shows("No declaration of camera in the project's files. A language server would look further"))
        caretOn(ide, "fun main").goToDeclaration()
        settle(window)
        assertTrue(window.shows("Cannot find a declaration to go to"))
    }

    @Test
    fun ctrlBGoesThroughDeclarationsOfTheSameName() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").goToDeclaration()
        settle(window)
        assertEquals(camera, ide.files.activePath, "the first by its path")
        // On that declaration, Ctrl+B goes on to the next one of the name.
        caretOn(ide, "fun move").let { it.document.setCaret(it.document.primary.head + 4); it.goToDeclaration() }
        settle(window)
        assertEquals("/work/kpui/src/main/Other.kt", ide.files.activePath)
    }

    @Test
    fun ctrlQShowsWhatADeclarationSaysAboutItself() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("fun move(by: Int)"), "its line")
        assertTrue(window.shows("Moves the camera [by] steps.") && window.shows("Negative steps go back."), "its comment")
        assertTrue(window.shows("function in MapCamera · src/main/MapCamera.kt"), "where it is")
        assertTrue(window.shows("1 more named move: Ctrl+B goes through them"))
        // One of this file, with a line comment.
        caretOn(ide, "helper").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("fun helper()") && window.shows("Does nothing yet."))
        assertTrue(window.shows("function · src/main/App.kt"))
        // Asked about something nothing is known of, it says so; a keyword shows nothing.
        caretOn(ide, "camera.move").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("Nothing is known about camera: no language server runs for this file"))
    }

    @Test
    fun findUsagesListsWhereTheNameIsWritten() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").findUsages()
        settle(window)
        settle(window)
        assertEquals(BottomTool.Usages, ide.bottomTool)
        assertEquals("move", ide.usages?.name)
        assertEquals(5, ide.usages?.locations?.size, "the call, two declarations and twice in the README; not 'Moves'")
        assertTrue(window.shows("camera.move(2)") && window.shows("Call move to move."))
    }

    @Test
    fun aFingerGoesToADeclarationFromTheToolbar() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val word = window.find { it.text?.contains("MapCamera()") == true }.first()
        window.longPress(Point(word.bounds.right - 20f, word.bounds.y + word.bounds.height / 2))
        settle(window)
        window.clickText("Go to declaration")
        settle(window)
        assertEquals(camera, ide.files.activePath)
    }

    @Test
    fun renameSaysThatItNeedsALanguageServer() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "helper")
        code.startRename()
        settle(window)
        assertFalse(code.renameOpen)
        assertTrue(window.shows("Without a language server only names inside a function can be renamed"))
    }

    @Test
    fun renameChangesWhatOnlyAFunctionKnows() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "camera.move")
        window.window.keyDown("f6", Modifiers(shift = true))
        settle(window)
        assertTrue(window.shows("Rename camera to"))
        // What does not fit is said at once, and the field stays.
        code.typeNewName("2nd")
        settle(window)
        assertTrue(window.shows("2nd is not a name here"))
        code.finishRename()
        settle(window)
        assertTrue(code.renameOpen)
        code.typeNewName("view")
        settle(window)
        code.finishRename()
        settle(window)
        assertFalse(code.renameOpen)
        assertEquals(appText.replace("val camera", "val view").replace("camera.move", "view.move"), code.document.rope.toString())
        code.document.undo()
        assertEquals(appText, code.document.rope.toString())
    }

    @Test
    fun aParameterThatOtherFilesSayKeepsItsName() {
        val ide = IdeView(MemoryFs(app to "fun boil(size: Int) = size\n", "/work/kpui/src/main/Tea.kt" to "val tea = boil(size = 3)\n", "/work/kpui/README.md" to "boil(size = 3)\n"), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "size")
        code.startRename()
        settle(window)
        code.typeNewName("cups")
        code.finishRename()
        settle(window)
        settle(window)
        assertTrue(window.shows("Tea.kt calls boil and says size: only a language server can rename that"))
        assertEquals("fun boil(size: Int) = size\n", code.document.rope.toString())
    }

    private val source = "/work/shop/src/cart.cpp"
    private val header = "/work/shop/src/cart.h"

    private fun shop() = MemoryFs(
        header to "#pragma once\n#include <vector>\n\nnamespace shop {\n\nstruct Item {\n    double price;\n};\n\nclass Cart {\npublic:\n    explicit Cart(int size);\n    ~Cart();\n\n    // The sum of all prices.\n    double total() const;\n\nprivate:\n    std::vector<Item> items;\n};\n\n}\n",
        source to "#include \"cart.h\"\n\n#define LARGEST 100\n\nnamespace shop {\n\nCart::Cart(int size) : items(size) {}\n\nCart::~Cart() = default;\n\ndouble Cart::total() const {\n    double sum = 0;\n    for (const Item& item : items) sum += item.price;\n    return sum;\n}\n\n}\n",
        "/work/shop/src/main.cpp" to "#include \"cart.h\"\n\nint main() {\n    shop::Cart cart(2);\n    return cart.total() > 0;\n}\n",
    )

    @Test
    fun cppGoesFromACallToTheHeaderAndTheSource() {
        val ide = IdeView(shop(), "/work/shop")
        val window = HeadlessWindow(1100, 700, clock = clock) { Themed(Theme.light(), ide) }
        host = window
        settle(window)
        ide.open("/work/shop/src/main.cpp")
        settle(window)
        // A class in its header, then a function there, and on to what it does.
        caretOn(ide, "Cart ").goToDeclaration()
        settle(window)
        assertEquals(header, ide.files.activePath)
        val code = caretOn(ide, "total")
        code.showHoverAtCaret()
        settle(window)
        settle(window)
        assertTrue(window.shows("double total() const;") && window.shows("The sum of all prices."))
        code.goToDeclaration()
        settle(window)
        assertEquals(source, ide.files.activePath)
        // The file's own functions, with the class that they belong to.
        ide.openStructure()
        settle(window)
        assertTrue(window.shows("LARGEST") && window.shows("~Cart") && window.shows("in Cart"))
        window.window.keyDown(Keys.Escape)
        ide.openGoToSymbol()
        ide.searchSymbol("Cart.tot")
        settle(window)
        assertEquals(listOf("src/cart.cpp", "src/cart.h"), ide.symbolMatches().map { it.symbol.file.relative })
    }

    private fun tea() = MemoryFs(
        "/work/tea/web/shop.ts" to """
            import { Item } from "./item"

            const LIMIT = 100

            /** Holds what is bought. */
            export class Basket<T extends Item> {
                private items: T[] = []
                onChange?: (count: number) => void

                constructor(readonly owner: string) {}

                get total(): number {
                    return this.items.reduce((sum, item) => sum + item.price, 0)
                }

                add(item: T) {
                    this.items.push(item)
                }
            }

            export interface Watcher {
                seen: Map<string, number>
                look(): void
            }

            export const open = async (owner: string) => new Basket(owner)
        """.trimIndent(),
        "/work/tea/brew/pot.py" to "class Teapot:\n    size = 4\n\n    def pour(self, cups):\n        '''Fills the cups.'''\n        return cups\n",
        "/work/tea/brew/main.py" to "from pot import Teapot\n\npot = Teapot()\npot.pour(2)\n",
        "/work/tea/native/leaf.rs" to "/// A leaf of tea.\n#[derive(Debug)]\npub struct Leaf {\n    age: u32,\n}\n\nimpl Leaf {\n    pub fn steep(&self) -> u32 {\n        self.age\n    }\n}\n",
        "/work/tea/server/kettle.go" to "package server\n\ntype Kettle struct {\n\tHeat int\n}\n\nfunc (k *Kettle) Boil() {}\n",
    )

    @Test
    fun otherLanguagesAreFoundWithoutAServerToo() {
        val ide = IdeView(tea(), "/work/tea")
        val window = HeadlessWindow(1100, 700, clock = clock) { Themed(Theme.light(), ide) }
        host = window
        settle(window)
        ide.open("/work/tea/brew/main.py")
        settle(window)
        val code = caretOn(ide, "pour")
        code.showHoverAtCaret()
        settle(window)
        settle(window)
        assertTrue(window.shows("def pour(self, cups)") && window.shows("Fills the cups."))
        code.goToDeclaration()
        settle(window)
        assertEquals("/work/tea/brew/pot.py", ide.files.activePath)
        for ((query, file) in listOf("Basket" to "web/shop.ts", "Teapot" to "brew/pot.py", "Leaf" to "native/leaf.rs", "Kettle" to "server/kettle.go")) {
            ide.openGoToSymbol(classes = true)
            ide.searchSymbol(query)
            settle(window)
            assertEquals(file, ide.symbolMatches().first().symbol.file.relative, query)
            window.window.keyDown(Keys.Escape)
        }
        ide.open("/work/tea/native/leaf.rs")
        settle(window)
        ide.openStructure()
        settle(window)
        assertTrue(window.shows("steep") && window.shows("in Leaf") && window.shows("age"))
    }

    @Test
    fun ctrlHAndCtrlAltBKnowTypesWithoutAServerToo() {
        val files = MemoryFs(
            "/work/zoo/src/Animal.kt" to "package zoo\n\ninterface Named\n\nabstract class Animal(val name: String) : Named, Comparable<Animal>\n",
            "/work/zoo/src/Cats.kt" to "package zoo\n\nopen class Cat(name: String) : Animal(name)\n\nclass Lion : Cat(\"Lion\") {\n    val prey: Animal? = null\n}\n",
            "/work/zoo/src/Dog.java" to "package zoo;\n\npublic class Dog extends Animal {\n    Dog() { super(\"Dog\"); }\n}\n",
            "/work/zoo/web/animal.ts" to "class Bird extends Animal {}\n",
        )
        val ide = IdeView(files, "/work/zoo")
        val window = HeadlessWindow(1100, 700, clock = clock) { Themed(Theme.light(), ide) }
        host = window
        settle(window)
        ide.open("/work/zoo/src/Cats.kt")
        settle(window)
        // From where the type is only named, too.
        val code = caretOn(ide, "Animal?")
        window.window.keyDown("h", Modifiers(control = true))
        settle(window)
        settle(window)
        fun shown() = ide.hierarchy!!.rows().map { "  ".repeat(it.depth) + it.item.name }
        assertEquals(listOf("Animal", "  Cat", "  Dog"), shown(), "Kotlin's and Java's, not TypeScript's")
        assertTrue(window.shows("Types around Animal") && window.shows("2 subtypes") && window.shows("Dog.java:3"))
        window.screenshot(File("build/editor/ide-type-hierarchy-offline.png"))
        window.find { it.text == "Cat" }.last().bounds.let { window.click(it.x + 2f, it.y + 2f) }
        window.window.keyDown(Keys.Right)
        settle(window)
        settle(window)
        assertEquals(listOf("Animal", "  Cat", "    Lion", "  Dog"), shown())
        window.click("hierarchy-Supertypes")
        settle(window)
        settle(window)
        assertEquals(listOf("Animal", "  Comparable", "  Named"), shown())
        // What a library has is shown where the project names it.
        assertTrue(window.shows("Animal.kt:5") && window.shows("Animal.kt:3"))
        window.clickText("Animal.kt:3")
        settle(window)
        assertEquals("/work/zoo/src/Animal.kt", ide.files.activePath)
        ide.open("/work/zoo/src/Cats.kt")
        settle(window)
        caretOn(ide, "Cat(name").goToImplementation()
        settle(window)
        settle(window)
        assertEquals(code.document.rope.toString().indexOf("Lion"), code.document.primary.head, "the only one is gone to")
        caretOn(ide, "Animal?").goToImplementation()
        settle(window)
        settle(window)
        assertEquals(listOf("Cats.kt", "Dog.java"), ide.usages!!.locations.map { it.uri.substringAfterLast('/') })
        assertTrue(window.shows("Implementations of Animal"))
    }

    @Test
    fun picturesOfOtherLanguages() {
        val out = File("build/editor").apply { mkdirs() }
        for ((path, name, theme) in listOf(Triple("web/shop.ts", "ts-light", Theme.light()), Triple("native/leaf.rs", "rs-dark", Theme.dark()))) {
            val ide = IdeView(tea(), "/work/tea")
            val window = HeadlessWindow(1100, 700, scale = 2f, clock = clock) { Themed(theme, ide) }
            host = window
            settle(window)
            ide.open("/work/tea/$path")
            settle(window)
            ide.openStructure()
            settle(window)
            window.advance(400)
            window.screenshot(File(out, "ide-structure-$name.png"))
            window.dispose()
            host = null
        }
    }

    @Test
    fun picturesOfCpp() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val ide = IdeView(shop(), "/work/shop")
            val window = HeadlessWindow(1100, 700, scale = 2f, clock = clock) { Themed(theme, ide) }
            host = window
            settle(window)
            ide.open(source)
            settle(window)
            ide.openStructure()
            settle(window)
            window.advance(400)
            window.screenshot(File(out, "ide-structure-cpp-$name.png"))
            window.dispose()
            host = null
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-quick-doc-offline" to Theme.light(), "ide-quick-doc-offline-dark" to Theme.dark(), "ide-usages-offline" to Theme.light())) {
            val ide = IdeView(project(), "/work/kpui")
            val window = open(ide, theme, scale = 2f)
            if (name.startsWith("ide-quick-doc")) caretOn(ide, "move").showHoverAtCaret() else caretOn(ide, "move").findUsages()
            settle(window)
            settle(window)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        for ((name, theme) in listOf("ide-rename-offline" to Theme.light(), "ide-rename-offline-dark" to Theme.dark())) {
            val ide = IdeView(project(), "/work/kpui")
            val window = open(ide, theme, scale = 2f)
            val code = caretOn(ide, "camera.move")
            code.startRename()
            settle(window)
            // The dark one shows what is said about a name that does not fit.
            code.typeNewName(if (name.endsWith("dark")) "2nd" else "view")
            settle(window)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-quick-doc-offline.png").length() > 0)
    }
}
