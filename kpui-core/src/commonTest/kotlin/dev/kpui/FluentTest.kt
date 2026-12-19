package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A view that renders whatever the test gives it. */
private class FluentView(private val content: FluentView.() -> Element) : View() {
    var clicks by state(0)

    override fun render(): Element = content()
}

/** The chained form of the DSL: the same calls as in a block, one after the other. */
class FluentTest {
    private val red = rgb(0xFF0000)
    private val blue = rgb(0x0000FF)

    /** What an element tree is made of, so that two trees can be compared. */
    private fun describe(element: Element): String = when (element) {
        is Div -> "div ${element.style} [${element.children.joinToString { describe(it) }}]"
        is Text -> "text '${element.content}' ${element.style}"
        else -> element::class.simpleName ?: "element"
    }

    private fun draw(content: FluentView.() -> Element): Pair<Window, FluentView> {
        val view = FluentView(content)
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f)
        return window to view
    }

    /** Where everything was painted: the boxes, and the texts with their positions. */
    private fun painted(window: Window): List<String> = window.scene.ops.map { op ->
        when (op) {
            is DrawOp.Text -> "text '${op.layout.text}' at ${op.x}, ${op.y}"
            is DrawOp.Quad -> "quad ${op.bounds} ${op.fill} ${op.radii}"
            else -> op::class.simpleName ?: "op"
        }
    }

    @Test
    fun everyStylingCallChainsAndGivesTheStyleOfTheBlockForm() {
        // Each function once, in the order of Styled.kt. That the chain compiles shows that
        // each returns what it was called on; the comparison, that it does the same there.
        val block = div {
            flex(); block(); hidden(); row(); col(); wrap(); grow(2f); shrink(3f); shrink0(); basis(10.px)
            flex1(); flexNone()
            itemsStart(); itemsCenter(); itemsEnd(); itemsStretch()
            selfStart(); selfCenter(); selfEnd(); selfStretch()
            justifyStart(); justifyCenter(); justifyEnd(); justifyBetween(); justifyAround(); justifyEvenly()
            center(); gap(1.px); gapX(2.px); gapY(3.px)
            w(4.px); h(5.px); size(6.px); size(7.px, 8.px); wFull(); hFull(); sizeFull()
            minW(9.px); minH(10.px); maxW(11.px); maxH(12.px)
            p(13.px); p(14.px, 15.px); px(16.px); py(17.px); pt(18.px); pr(19.px); pb(20.px); pl(21.px)
            m(22.px); mx(23.px); my(24.px); mt(25.px); mr(26.px); mb(27.px); ml(28.px)
            absolute(); relative(); left(29.px); top(30.px); right(31.px); bottom(32.px); inset(33.px)
            bg(red); border(1.px, blue); border(2.px); borderColor(red)
            borderT(3.px); borderR(4.px); borderB(5.px); borderL(6.px)
            rounded(7.px); rounded(1.px, 2.px, 3.px, 4.px); roundedT(8.px); roundedB(9.px); roundedFull()
            shadow(red, 4.px); shadowSm(); shadowMd(); shadowLg(); shadowNone(); shadow(blue, 2.px, 1.px, 1.px, 1.px)
            opacity(0.5f); overflowHidden(); overflowScroll(); overflowXScroll(); overflowYScroll()
            cursor(Cursor.Grab); cursorPointer()
            textColor(blue); textSize(15.px); fontWeight(FontWeight.Light); fontFamily("Mono")
            medium(); semibold(); bold(); italic(); underline(); lineThrough(); lineHeight(1.5f)
            textStart(); textCenter(); textEnd()
        }
        val chain: Div = div()
            .flex().block().hidden().row().col().wrap().grow(2f).shrink(3f).shrink0().basis(10.px)
            .flex1().flexNone()
            .itemsStart().itemsCenter().itemsEnd().itemsStretch()
            .selfStart().selfCenter().selfEnd().selfStretch()
            .justifyStart().justifyCenter().justifyEnd().justifyBetween().justifyAround().justifyEvenly()
            .center().gap(1.px).gapX(2.px).gapY(3.px)
            .w(4.px).h(5.px).size(6.px).size(7.px, 8.px).wFull().hFull().sizeFull()
            .minW(9.px).minH(10.px).maxW(11.px).maxH(12.px)
            .p(13.px).p(14.px, 15.px).px(16.px).py(17.px).pt(18.px).pr(19.px).pb(20.px).pl(21.px)
            .m(22.px).mx(23.px).my(24.px).mt(25.px).mr(26.px).mb(27.px).ml(28.px)
            .absolute().relative().left(29.px).top(30.px).right(31.px).bottom(32.px).inset(33.px)
            .bg(red).border(1.px, blue).border(2.px).borderColor(red)
            .borderT(3.px).borderR(4.px).borderB(5.px).borderL(6.px)
            .rounded(7.px).rounded(1.px, 2.px, 3.px, 4.px).roundedT(8.px).roundedB(9.px).roundedFull()
            .shadow(red, 4.px).shadowSm().shadowMd().shadowLg().shadowNone().shadow(blue, 2.px, 1.px, 1.px, 1.px)
            .opacity(0.5f).overflowHidden().overflowScroll().overflowXScroll().overflowYScroll()
            .cursor(Cursor.Grab).cursorPointer()
            .textColor(blue).textSize(15.px).fontWeight(FontWeight.Light).fontFamily("Mono")
            .medium().semibold().bold().italic().underline().lineThrough().lineHeight(1.5f)
            .textStart().textCenter().textEnd()
        assertEquals(block.style, chain.style)
        // Not the style nobody touched: the calls arrived.
        assertEquals(TextAlign.End, chain.style.textAlign)
        assertEquals(Edges(18f, 19f, 20f, 21f), chain.style.padding)
    }

    @Test
    fun aConditionInAChainIsAnIfInABlock() {
        fun row(selected: Boolean, badge: String?): Div = div().row().px(4.px)
            .applyIf(selected) { bg(red).textColor(blue) }
            .applyNotNull(badge) { text(it) }
            .gap(2.px)
        fun block(selected: Boolean, badge: String?): Div = div {
            row(); px(4.px)
            if (selected) { bg(red); textColor(blue) }
            if (badge != null) text(badge)
            gap(2.px)
        }
        for (selected in listOf(false, true)) for (badge in listOf(null, "3")) {
            assertEquals(describe(block(selected, badge)), describe(row(selected, badge)), "selected $selected, badge $badge")
        }
        assertEquals(red, row(true, null).style.background)
        assertEquals(null, row(false, null).style.background)
        assertEquals(1, row(false, "3").children.size)
        // The chain goes on with the type it had, and the same works where styles are refined.
        val label: Text = text("a").applyIf(true) { bold() }.applyNotNull(12.px) { size(it) }.color(red)
        assertEquals(FontWeight.Bold, label.style.fontWeight)
        assertEquals(12f, label.style.fontSize)
        val scope = StyleScope(Style())
        div().hover { applyIf(true) { bg(blue) }.applyIf(false) { bg(red) } }.hoverStyle!!.invoke(scope)
        assertEquals(blue, scope.style.background)
    }

    @Test
    fun aChainKeepsTheTypeItStartedWith() {
        val label: Text = text("a").bold().w(40.px).color(red).size(12.px).ellipsis()
        assertEquals(FontWeight.Bold, label.style.fontWeight)
        assertEquals(12f, label.style.fontSize)

        val field: TextInput = textInput("", {}).w(80.px).placeholder("Name").onSubmit {}
        assertEquals(80.px, field.style.width)

        val symbol: Icon = icon("M0 0h24").size(16.px).stroke().color(blue)
        assertEquals(blue, symbol.style.textColor)

        // Refinements are `Styled` as well, so the calls chain in them too.
        val box = div().hover { bg(red).textColor(blue) }
        val scope = StyleScope(Style())
        box.hoverStyle!!.invoke(scope)
        assertEquals(red, scope.style.background)
        assertEquals(blue, scope.style.textColor)
    }

    @Test
    fun childrenAddedInAChainMakeTheTreeOfTheBlockForm() {
        val block = div {
            row(); gap(8.px)
            text("Name") { bold() }
            div {
                col()
                text("first")
                text("second")
            }
            spacer()
            text("end")
        }
        val chain = div().row().gap(8.px)
            .child(text("Name").bold())
            .child(div().col().children(text("first"), text("second")))
            .children(listOf(spacer()))
            .child("end")
        assertEquals(describe(block), describe(chain))
    }

    @Test
    fun childReturnsTheParentAndAddReturnsTheChild() {
        val parent = div()
        val label = Text("a")
        assertSame(parent, parent.child(label))
        assertSame(parent, parent.children(Text("b"), Text("c")))
        val added = Text("d")
        assertSame(added, parent.add(added))
        assertEquals(listOf("a", "b", "c", "d"), parent.children.map { (it as Text).content })
    }

    @Test
    fun aChainInsideABlockMovesItsChildrenOutOfTheBlock() {
        // In a block, `div()` and `text()` add what they make to the block's element. `child`
        // takes it from there, so nothing is in the tree twice.
        val mixed = div {
            div().row().child(text("a")).child(div().child(text("b")))
            text("c")
        }
        val block = div {
            div {
                row()
                text("a")
                div { text("b") }
            }
            text("c")
        }
        assertEquals(describe(block), describe(mixed))
    }

    @Test
    fun addingAChildAgainDoesNotDoubleIt() {
        val twice = div { child(text("a")) }
        assertEquals(1, twice.children.size)

        // Added again later, it moves to the end and its former neighbours close up.
        val a = Text("a")
        val b = Text("b")
        val c = Text("c")
        val parent = div().children(a, b, c).child(a)
        assertEquals(listOf<Element>(b, c, a), parent.children)
        assertEquals(listOf(0, 1, 2), parent.children.map { it.indexInParent })

        // And so does an element that is given to another parent.
        val other = div().child(c)
        assertEquals(listOf<Element>(b, a), parent.children)
        assertEquals(listOf(0, 1), parent.children.map { it.indexInParent })
        assertEquals(listOf<Element>(c), other.children)
        assertSame(other, c.parent)
    }

    @Test
    fun aChainedViewPaintsWhatItsBlockTwinPaints() {
        val (blockWindow, _) = draw {
            div {
                col(); gap(4.px); p(10.px); bg(red)
                text("Title") { bold() }
                div {
                    row(); gap(6.px)
                    div { size(20.px); bg(blue); rounded(4.px) }
                    text("detail")
                }
            }
        }
        val (chainWindow, _) = draw {
            div().col().gap(4.px).p(10.px).bg(red)
                .child(text("Title").bold())
                .child(
                    div().row().gap(6.px)
                        .child(div().size(20.px).bg(blue).rounded(4.px))
                        .child("detail"),
                )
        }
        assertEquals(painted(blockWindow), painted(chainWindow))
        assertEquals(4, painted(chainWindow).size)
    }

    @Test
    fun handlersAndIdsChain() {
        val (window, view) = draw {
            div().child(div().id("target").size(50.px).cursorPointer().onClick { clicks++ }.hover { bg(red) })
        }
        window.mouseDown(10f, 10f)
        window.mouseUp(10f, 10f)
        assertEquals(1, view.clicks)
    }

    @Test
    fun aListKeepsItsRowsWhenItScrolls() {
        // `UniformList` replaces its children on every scroll and adds the rows it keeps again;
        // they must come out once each and in order.
        val (window, _) = draw {
            div().sizeFull().child(uniformList(1000, 20.px, block = { h(100.px) }) { index -> text("row $index") })
        }
        fun rows() = window.scene.ops.filterIsInstance<DrawOp.Text>()
            .map { it.layout.text.removePrefix("row ").toInt() }
        window.draw(200f, 200f)
        // Five rows are in view, and three more are built on either side of them.
        assertEquals((0 until 8).toList(), rows())
        window.scroll(10f, 10f, 0f, 200f)
        window.draw(200f, 200f)
        assertEquals((7 until 18).toList(), rows())
        window.scroll(10f, 10f, 0f, 40f)
        window.draw(200f, 200f)
        assertEquals((9 until 20).toList(), rows())
    }
}
