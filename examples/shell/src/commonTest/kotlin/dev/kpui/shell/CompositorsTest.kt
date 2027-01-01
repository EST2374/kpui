package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlin.test.*

/** What Hyprland, Sway, niri and wlr-randr answer, read into the model, and what is sent back to change monitors. */
class CompositorsTest {
    @Test
    fun hyprlandsAnswers() {
        val desk = hyprlandDesk(
            parseJson("""[{"id":1,"windows":2,"monitor":"eDP-1","lastwindowtitle":"Editor"},{"id":4,"windows":0,"monitor":"DP-2","lastwindowtitle":""}]"""),
            parseJson("""[{"name":"eDP-1","focused":true,"activeWorkspace":{"id":1}},{"name":"DP-2","focused":false,"activeWorkspace":{"id":4}}]"""),
            parseJson("""{"title":"Editor","address":"0xa"}"""),
        )!!
        assertEquals(listOf(Workspace(1, 2, screen = "eDP-1"), Workspace(4, 0, screen = "DP-2")), desk.workspaces)
        assertEquals(listOf(ScreenState("eDP-1", 1, "Editor"), ScreenState("DP-2", 4, "")), desk.screens)
        assertEquals("eDP-1", desk.focused)
        assertEquals("Editor", desk.title)
        assertEquals("DE", hyprlandLayout(parseJson("""{"keyboards":[{"main":true,"layout":"us, de","active_layout_index":1}]}""")))
    }

    // As Hyprland 0.57.2 answers with a rule `workspace = "name:gaming"` and a scratchpad in use: only numbers have an id.
    @Test
    fun hyprlandsWorkspacesWithNames() {
        val space = """{"address":"gaming","type":"normal","name":"gaming"}"""
        val desk = hyprlandDesk(
            parseJson(
                """
                [{"address":"1","id":1,"name":"1","windows":2,"monitor":"eDP-1","lastwindowtitle":"Editor"},
                 {"address":"gaming","type":"normal","name":"gaming","windows":1,"monitor":"eDP-1","lastwindowtitle":"Celeste"},
                 {"address":"special:notes","type":"special","name":"special:notes","windows":1,"monitor":"eDP-1","lastwindowtitle":"Notes"},
                 {"address":"special","type":"special","name":"special","windows":1,"monitor":"eDP-1","lastwindowtitle":"Files"}]
                """,
            ),
            parseJson("""[{"name":"eDP-1","focused":true,"activeWorkspace":$space}]"""),
            parseJson("""{"title":"Celeste","address":"0xa"}"""),
        )!!
        // It has the first number after the five that are always there.
        assertEquals(listOf(1, 6), desk.workspaces.filter { it.listed }.map { it.shown })
        val gaming = hyprlandId(parseJson(space))
        assertTrue(gaming < 0)
        assertEquals(gaming, desk.workspaces.single { it.named }.id)
        assertEquals(listOf(ScreenState("eDP-1", gaming, "Celeste")), desk.screens)
        val window = """{"address":"0xa","mapped":true,"class":"steam_app_504230","title":"Celeste","workspace":$space,"focusHistoryID":0}"""
        assertEquals(gaming, hyprlandWindows(parseJson("[$window]"), "0xa")!!.single().workspace)
        // Before 0.57 they had one, below zero.
        val before = hyprlandDesk(
            parseJson("""[{"id":-1337,"name":"gaming","windows":1,"monitor":"eDP-1"},{"id":-98,"name":"special:notes","windows":1,"monitor":"eDP-1"}]"""),
            parseJson("""[{"name":"eDP-1","focused":true,"activeWorkspace":{"id":-1337,"name":"gaming"}}]"""),
            parseJson("{}"),
        )!!
        assertEquals(listOf(-1337 to 6), before.workspaces.filter { it.listed }.map { it.id to it.shown })
        // Numbers that exist keep theirs, and several names follow one another.
        val many = hyprlandDesk(
            parseJson("""[{"name":"music","monitor":"eDP-1"},{"id":7,"name":"7","monitor":"eDP-1"},{"name":"gaming","monitor":"eDP-1"}]"""),
            parseJson("""[{"name":"eDP-1","focused":true,"activeWorkspace":{"id":7,"name":"7"}}]"""),
            parseJson("{}"),
        )!!
        assertEquals(listOf(9, 7, 8), many.workspaces.map { it.shown })
    }

    // Sway's tree, cut down to what is read: two outputs, a workspace with a split and a floating window, an empty one.
    private val swayTree = parseJson(
        """
        {"id":1,"type":"root","focus":[3,2],"nodes":[
          {"id":2,"type":"output","name":"HDMI-A-1","focus":[20],"nodes":[
            {"id":20,"type":"workspace","name":"2","num":2,"focus":[],"nodes":[],"floating_nodes":[]}]},
          {"id":3,"type":"output","name":"eDP-1","focus":[10],"nodes":[
            {"id":10,"type":"workspace","name":"1","num":1,"focus":[13,11],"floating_nodes":[
              {"id":13,"type":"floating_con","name":"Calculator","app_id":"calc","pid":30,"focused":false,"nodes":[]}],
             "nodes":[
              {"id":11,"type":"con","name":null,"focus":[15,14],"nodes":[
                {"id":14,"type":"con","name":"Terminal","app_id":"foot","pid":10,"focused":false,"nodes":[]},
                {"id":15,"type":"con","name":"Firefox","app_id":null,"window_properties":{"class":"firefox"},"pid":20,"focused":true,"nodes":[]}]}]},
            {"id":12,"type":"workspace","name":"music","num":-1,"focus":[],"nodes":[],"floating_nodes":[]}]}]}
        """,
    )
    private val swayWorkspaces = parseJson(
        """
        [{"num":1,"name":"1","visible":true,"focused":true,"urgent":false,"output":"eDP-1"},
         {"num":-1,"name":"music","visible":false,"focused":false,"urgent":false,"output":"eDP-1"},
         {"num":2,"name":"2","visible":true,"focused":false,"urgent":true,"output":"HDMI-A-1"}]
        """,
    )

    @Test
    fun swaysWorkspacesAndWindows() {
        val desk = swayDesk(swayWorkspaces, swayTree)!!
        // A workspace with a name and no number is none the bar can show.
        assertEquals(listOf(Workspace(1, 3, screen = "eDP-1"), Workspace(2, 0, urgent = true, screen = "HDMI-A-1")), desk.workspaces)
        // The calculator was in front last on workspace 1, but floats: the focus list says the split came after it.
        assertEquals(listOf(ScreenState("eDP-1", 1, "Calculator"), ScreenState("HDMI-A-1", 2, "")), desk.screens)
        assertEquals("eDP-1", desk.focused)
        assertEquals("Firefox", desk.title)

        val windows = swayWindows(swayTree)!!
        assertEquals(listOf("calc", "firefox", "foot"), windows.map { it.app })
        assertEquals(listOf(0, 1, 2), windows.map { it.recent })
        assertEquals("15", windows.single { it.active }.id)
        assertTrue(windows.all { it.workspace == 1 })
    }

    @Test
    fun swaysEmptyWorkspaceHasNoTitle() {
        val workspaces = parseJson("""[{"num":2,"name":"2","visible":true,"focused":true,"urgent":false,"output":"HDMI-A-1"}]""")
        assertEquals("", swayDesk(workspaces, swayTree)!!.title)
    }

    @Test
    fun swaysMonitorsAndCommands() {
        val monitors = swayMonitors(
            parseJson(
                """
                [{"name":"eDP-1","make":"BOE","model":"0x0BCA","active":true,"rect":{"x":0,"y":0,"width":1536,"height":960},"scale":2.0,
                  "transform":"90","current_mode":{"width":3072,"height":1920,"refresh":120002},
                  "modes":[{"width":3072,"height":1920,"refresh":60000},{"width":3072,"height":1920,"refresh":120002}]},
                 {"name":"HDMI-A-1","make":"Unknown","model":"Unknown","active":false,"rect":{"x":0,"y":0,"width":0,"height":0},"scale":-1.0,
                  "transform":"normal","modes":[{"width":1920,"height":1080,"refresh":60000}]}]
                """,
            ),
        )!!
        val laptop = monitors[0]
        assertEquals(Monitor("eDP-1", "BOE 0x0BCA", 3072, 1920, 120.002f, 0, 0, 2f, 1, false, listOf("3072x1920@60.00Hz", "3072x1920@120.00Hz"), listOf("3072x1920@60.000Hz", "3072x1920@120.002Hz")), laptop)
        assertTrue(monitors[1].disabled)
        assertEquals("", monitors[1].description)

        val rule = liveRule(laptop).with("mode", "3072x1920@60.00").with("transform", null).with("position", "auto-right")
        // Sway wants the rate it knows; Hyprland's words for a place mean nothing to it.
        assertEquals("output \"eDP-1\" enable mode 3072x1920@60.000Hz scale 2 transform normal adaptive_sync off", swayOutputCommand(rule, laptop))
        assertEquals("output \"HDMI-A-1\" disable", swayOutputCommand(liveRule(monitors[1]), monitors[1]))
        // Switched on, a monitor that was off takes the mode it likes best.
        assertEquals("output \"HDMI-A-1\" enable position 0 0 scale 1 transform normal adaptive_sync off", swayOutputCommand(liveRule(monitors[1]).with("disabled", null), monitors[1]))
    }

    private val niriWorkspaces = parseJson(
        """
        [{"id":7,"idx":2,"name":null,"output":"eDP-1","is_urgent":false,"is_active":false,"is_focused":false,"active_window_id":null},
         {"id":3,"idx":1,"name":null,"output":"eDP-1","is_urgent":false,"is_active":true,"is_focused":true,"active_window_id":21},
         {"id":5,"idx":1,"name":null,"output":"DP-1","is_urgent":true,"is_active":true,"is_focused":false,"active_window_id":22}]
        """,
    )
    private val niriWindows = parseJson(
        """
        [{"id":21,"title":"Terminal","app_id":"foot","workspace_id":3,"is_focused":true,"focus_timestamp":{"secs":100,"nanos":5}},
         {"id":22,"title":"Music","app_id":"music","workspace_id":5,"is_focused":false,"focus_timestamp":{"secs":90,"nanos":0}},
         {"id":23,"title":"Mail","app_id":"mail","workspace_id":3,"is_focused":false,"focus_timestamp":{"secs":95,"nanos":0}}]
        """,
    )

    @Test
    fun nirisWorkspacesAreNumberedOnEachMonitor() {
        val desk = niriDesk(niriWorkspaces, niriWindows)!!
        assertEquals(
            listOf(Workspace(5, 1, urgent = true, screen = "DP-1", shown = 1), Workspace(3, 2, screen = "eDP-1", shown = 1), Workspace(7, 0, screen = "eDP-1", shown = 2)),
            desk.workspaces,
        )
        assertEquals(listOf(ScreenState("eDP-1", 3, "Terminal"), ScreenState("DP-1", 5, "Music")), desk.screens)
        assertEquals("eDP-1", desk.focused)
        assertEquals("Terminal", desk.title)
        assertEquals(listOf("foot", "mail", "music"), niriWindows(niriWindows)!!.map { it.app })

        val answer = parseJson("""{"Ok":{"Workspaces":[]}}""")
        assertEquals(emptyList<Any?>(), niriAnswer(answer, "Workspaces"))
        assertNull(niriAnswer(parseJson("""{"Err":"no"}"""), "Workspaces"))
        assertEquals("WindowFocusChanged", niriEventName("""{"WindowFocusChanged":{"id":21}}"""))
    }

    @Test
    fun theBarShowsNirisNumbersAndGoesByItsIds() {
        val calls = ArrayList<String>()
        val model = ShellModel(object : ShellSystem { override fun focusWorkspace(id: Int) { calls.add("workspace $id") } })
        val desk = niriDesk(niriWorkspaces, niriWindows)!!
        model.fixedWorkspaces = false
        model.workspaces = desk.workspaces
        model.screens = desk.screens
        model.focusedScreen = desk.focused
        model.activeWorkspace = model.workspaceOn(desk.focused)
        assertEquals(listOf(1, 2), model.workspacesOn("eDP-1").map { it.shown })
        model.stepWorkspace(1, "eDP-1")
        assertEquals(listOf("workspace 7"), calls)

        val window = HeadlessWindow(1200, 600) { BarView(model, shellThemes(ThemeMode.Dark), "eDP-1") }
        window.render()
        assertEquals(1, window.find { it.key == "workspace-7" }.size)
        assertEquals(listOf("1", "2"), window.find { it.key == "workspace-3" || it.key == "workspace-7" }.flatMap { found -> window.find { it.text != null && found.bounds.contains(it.bounds.center) } }.mapNotNull { it.text })
        window.dispose()
    }

    @Test
    fun withoutFixedWorkspacesOnlyThoseThatExistAreShown() {
        val model = ShellModel(object : ShellSystem {})
        assertEquals(listOf(1, 2, 3, 4, 5), model.shownWorkspaces.map { it.id })
        model.fixedWorkspaces = false
        // A desktop that tells of none, such as KDE's, has no island for them in the bar.
        assertEquals(emptyList(), model.shownWorkspaces)
        val window = HeadlessWindow(1200, 600) { BarView(model, shellThemes(ThemeMode.Dark), "") }
        window.render()
        assertEquals(emptyList(), window.find { it.key == "workspaces" })
        window.dispose()
    }

    @Test
    fun nirisMonitorsAndCommands() {
        val monitors = niriMonitors(
            parseJson(
                """
                {"Ok":{"Outputs":{
                  "eDP-1":{"name":"eDP-1","make":"BOE","model":"NE160","serial":null,"current_mode":1,
                    "modes":[{"width":2560,"height":1600,"refresh_rate":60000,"is_preferred":false},{"width":2560,"height":1600,"refresh_rate":165004,"is_preferred":true}],
                    "logical":{"x":0,"y":0,"width":1707,"height":1067,"scale":1.5,"transform":"Flipped90"}},
                  "DP-1":{"name":"DP-1","make":"Dell","model":"U2720Q","serial":"X","current_mode":null,"modes":[{"width":3840,"height":2160,"refresh_rate":59997,"is_preferred":true}],"logical":null}}}}
                """,
            ).at("Ok", "Outputs"),
        )!!
        assertEquals(listOf("DP-1", "eDP-1"), monitors.map { it.name })
        assertEquals(listOf("2560x1600@60.00Hz", "2560x1600@165.00Hz"), monitors[1].modes)
        assertEquals(Monitor("eDP-1", "BOE NE160", 2560, 1600, 165.004f, 0, 0, 1.5f, 5, false, monitors[1].modes, listOf("2560x1600@60.000Hz", "2560x1600@165.004Hz")), monitors[1])
        assertTrue(monitors[0].disabled)

        val rule = liveRule(monitors[1]).with("mode", "2560x1600@165.00").with("position", "1920x0").with("vrr", "1")
        assertEquals(
            listOf(
                "output eDP-1 on", "output eDP-1 mode 2560x1600@165.004", "output eDP-1 position set 1920 0", "output eDP-1 scale 1.5",
                "output eDP-1 transform flipped-90", "output eDP-1 vrr on",
            ),
            niriOutputCommands(rule, monitors[1]).map { it.joinToString(" ") },
        )
        assertEquals(listOf(listOf("output", "DP-1", "off")), niriOutputCommands(liveRule(monitors[0]), monitors[0]))
        assertEquals("output eDP-1 mode auto", niriOutputCommands(rule.with("mode", "preferred"), monitors[1])[1].joinToString(" "))
        assertEquals("output eDP-1 position auto", niriOutputCommands(rule.with("position", "auto"), monitors[1])[2].joinToString(" "))
    }

    @Test
    fun wlrRandrsMonitorsAndArguments() {
        val monitors = wlrRandrMonitors(
            parseJson(
                """
                [{"name":"eDP-1","description":"Lenovo Group Limited 0x8AB1  (eDP-1)","enabled":true,
                  "modes":[{"width":3072,"height":1920,"refresh":60.000000,"preferred":true,"current":false},{"width":3072,"height":1920,"refresh":120.001999,"preferred":false,"current":true}],
                  "position":{"x":0,"y":0},"transform":"normal","scale":2.000000,"adaptive_sync":false}]
                """,
            ),
        )!!
        val laptop = monitors.single()
        assertEquals(Monitor("eDP-1", "Lenovo Group Limited 0x8AB1", 3072, 1920, 120.002f, 0, 0, 2f, 0, false, listOf("3072x1920@60.00Hz", "3072x1920@120.00Hz"), listOf("3072x1920@60.000Hz", "3072x1920@120.002Hz")), laptop)
        assertEquals(
            "--output eDP-1 --on --mode 3072x1920@120.002Hz --pos 0,0 --scale 1.5 --transform 180 --adaptive-sync disabled",
            wlrRandrArguments(liveRule(laptop).with("scale", "1.5").with("transform", "2"), laptop).joinToString(" "),
        )
    }

    @Test
    fun onlyRulesThatChangeSomethingAreSent() {
        val laptop = Monitor("eDP-1", "", 3072, 1920, 120f, 0, 0, 2f, 0, false, listOf("3072x1920@120.00Hz"))
        val other = Monitor("DP-1", "", 1920, 1080, 60f, 1536, 0, 1f, 0, false, listOf("1920x1080@60.00Hz"))
        val rules = listOf(liveRule(laptop), liveRule(other).with("scale", "1.25"))
        assertEquals(listOf("DP-1"), changedRules(rules, listOf(laptop, other)).map { it.output })
    }

    @Test
    fun layoutsByTheirDescription() {
        val xml = """
            <xkbConfigRegistry><layoutList>
              <layout><configItem><name>us</name><shortDescription>en</shortDescription><description>English (US)</description></configItem>
                <variantList><variant><configItem><name>intl</name><description>English (US, intl., with dead keys)</description></configItem></variant></variantList></layout>
              <layout><configItem><name>de</name><description>German</description></configItem>
                <variantList><variant><configItem><name>nodeadkeys</name><description>German (no dead keys)</description></configItem></variant></variantList></layout>
            </layoutList></xkbConfigRegistry>
        """
        val codes = layoutCodes(xml)
        assertEquals("us", codes["English (US, intl., with dead keys)"])
        assertEquals("DE", layoutShort("German (no dead keys)", codes))
        assertEquals("FR", layoutShort("French", emptyMap()))
        assertEquals("DE", swayLayout(parseJson("""[{"type":"pointer"},{"type":"keyboard","xkb_layout_names":["English (US)","German"],"xkb_active_layout_index":1}]"""), codes))
        assertEquals("", swayLayout(parseJson("""[{"type":"keyboard","xkb_layout_names":["German"],"xkb_active_layout_index":0}]"""), codes))
        assertEquals("US", niriLayout(parseJson("""{"names":["English (US)","German"],"current_idx":0}"""), codes))
    }
}
