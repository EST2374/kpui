#!/usr/bin/env python3
"""Prints what AT-SPI, and so Orca, sees of a kpui program, and presses or sets elements through it.

Run it through check-atspi.sh (or kpui-core/scripts/check-atspi-jvm.sh for the JVM window), which
starts the program on a bus of its own. Arguments:
  --app NAME         the program's name on the bus, for one whose toolkit is not called "kpui"
                     (the JVM's ATK wrapper names none; its programs go by their window's title)
  --lines N          print at most N lines of the tree (default 200)
  --press NAME:ROLE  run the first action of the element, as Orca's "activate" does
  --set NAME:ROLE=V  set a slider's value through AT-SPI's Value interface
  --type NAME:ROLE=T set a text field's text through AT-SPI's EditableText interface
  --select NAME:ROLE=A..B
                     select in a text field through AT-SPI's Text interface (A..A moves the caret)
  --text NAME:ROLE   print what AT-SPI's Text interface reads of an element: text, caret,
                     selection, the words, the first character's box and the lines
Roles are AT-SPI's names: "button", "check box", "radio button", "slider", ...
"""
import argparse
import time

import gi

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi  # noqa: E402


def application(name):
    desktop = Atspi.get_desktop(0)
    for _ in range(50):
        for i in range(desktop.get_child_count()):
            app = desktop.get_child_at_index(i)
            if app is None:
                continue
            if app.get_name() == name if name else app.get_toolkit_name() == "kpui":
                return app
        time.sleep(0.2)
    raise SystemExit("no kpui program on the AT-SPI bus")


def describe(node):
    parts = [node.get_role_name(), repr(node.get_name())]
    states = node.get_state_set()
    for state in (Atspi.StateType.CHECKED, Atspi.StateType.SELECTED, Atspi.StateType.EXPANDED,
                  Atspi.StateType.FOCUSED, Atspi.StateType.FOCUSABLE, Atspi.StateType.MULTI_LINE):
        if states.contains(state):
            parts.append(state.value_nick)
    if states.contains(Atspi.StateType.EXPANDABLE) and not states.contains(Atspi.StateType.EXPANDED):
        parts.append("collapsed")
    level = (node.get_attributes() or {}).get("level")
    if level:
        parts.append("level=" + level)
    if not states.contains(Atspi.StateType.SENSITIVE):
        parts.append("disabled")
    value = node.get_value_iface()
    if value is not None:
        parts.append("value=%g of %g..%g" % (value.get_current_value(), value.get_minimum_value(), value.get_maximum_value()))
    action = node.get_action_iface()
    if action is not None and action.get_n_actions() > 0:
        parts.append("actions=" + ",".join(action.get_action_name(i) for i in range(action.get_n_actions())))
    if node.get_role() != Atspi.Role.APPLICATION:
        box = node.get_extents(Atspi.CoordType.WINDOW)
        parts.append("@%d,%d %dx%d" % (box.x, box.y, box.width, box.height))
    return " ".join(parts)


def walk(node, depth, out, limit):
    if len(out) >= limit:
        return
    out.append("  " * depth + describe(node))
    for i in range(node.get_child_count()):
        walk(node.get_child_at_index(i), depth + 1, out, limit)


def find(node, name, role):
    if node.get_name() == name and node.get_role_name() == role:
        return node
    for i in range(node.get_child_count()):
        hit = find(node.get_child_at_index(i), name, role)
        if hit is not None:
            return hit
    return None


def target(app, spec):
    name, _, role = spec.rpartition(":")
    node = find(app, name, role)
    if node is None:
        raise SystemExit("not found: " + spec)
    return node


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--app")
    parser.add_argument("--lines", type=int, default=200)
    parser.add_argument("--press", action="append", default=[])
    parser.add_argument("--set", action="append", default=[])
    parser.add_argument("--type", action="append", default=[])
    parser.add_argument("--select", action="append", default=[])
    parser.add_argument("--text", action="append", default=[])
    args = parser.parse_args()
    app = application(args.app)
    for spec in args.press:
        node = target(app, spec)
        print("press", describe(node))
        node.get_action_iface().do_action(0)
        time.sleep(0.5)
    for spec in args.set:
        what, _, number = spec.rpartition("=")
        node = target(app, what)
        print("set", describe(node), "to", number)
        node.get_value_iface().set_current_value(float(number))
        time.sleep(0.5)
    for spec in args.type:
        what, _, typed = spec.partition("=")
        node = target(app, what)
        print("type", describe(node), repr(typed))
        Atspi.EditableText.set_text_contents(node, typed)
        time.sleep(0.5)
    for spec in args.select:
        what, _, span = spec.rpartition("=")
        start, _, end = span.partition("..")
        node = target(app, what)
        print("select", describe(node), span)
        # AccessKit reports caret and selection of the focused field only, the one Orca reads.
        Atspi.Component.grab_focus(node)
        time.sleep(0.5)
        if start == end:
            Atspi.Text.set_caret_offset(node, int(start))
        else:
            Atspi.Text.set_selection(node, 0, int(start), int(end))
        time.sleep(0.5)
    out = []
    walk(app, 0, out, args.lines)
    print("\n".join(out))
    for spec in args.text:
        print_text(target(app, spec))


def print_text(node):
    # The interfaces' methods are called through their classes: the node itself is what
    # get_text_iface returns, and Accessible has a get_text of its own.
    text = Atspi.Text
    if node.get_text_iface() is None:
        raise SystemExit("no Text interface: " + describe(node))
    count = text.get_character_count(node)
    print("text of", describe(node))
    print("  characters", count, repr(text.get_text(node, 0, -1)))
    print("  caret", text.get_caret_offset(node))
    for i in range(text.get_n_selections(node)):
        span = text.get_selection(node, i)
        print("  selection", span.start_offset, span.end_offset)
    offset = 0
    words = []
    while offset < count and len(words) < 20:
        word = text.get_string_at_offset(node, offset, Atspi.TextGranularity.WORD)
        if word.end_offset <= offset:
            break
        words.append(word.content)
        offset = word.end_offset
    print("  words", words)
    if count > 0:
        box = text.get_character_extents(node, 0, Atspi.CoordType.WINDOW)
        print("  first character @%d,%d %dx%d" % (box.x, box.y, box.width, box.height))
    # Lines, as Orca reads them with the arrow keys, each with the box of its first character.
    offset = 0
    lines = 0
    while offset < count and lines < 8:
        line = text.get_string_at_offset(node, offset, Atspi.TextGranularity.LINE)
        if line.end_offset <= offset:
            break
        box = text.get_character_extents(node, line.start_offset, Atspi.CoordType.WINDOW)
        print("  line %d..%d @%d,%d %r" % (line.start_offset, line.end_offset, box.x, box.y, line.content))
        offset = line.end_offset
        lines += 1


main()
