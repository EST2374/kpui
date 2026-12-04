#!/usr/bin/env python3
"""Prints what AT-SPI, and so Orca, sees of a kpui program, and presses or sets elements through it.

Run it through check-atspi.sh, which starts the program on a bus of its own. Arguments:
  --lines N          print at most N lines of the tree (default 200)
  --press NAME:ROLE  run the first action of the element, as Orca's "activate" does
  --set NAME:ROLE=V  set a slider's value through AT-SPI's Value interface
Roles are AT-SPI's names: "button", "check box", "radio button", "slider", ...
"""
import argparse
import time

import gi

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi  # noqa: E402


def application():
    desktop = Atspi.get_desktop(0)
    for _ in range(50):
        for i in range(desktop.get_child_count()):
            app = desktop.get_child_at_index(i)
            if app is not None and app.get_toolkit_name() == "kpui":
                return app
        time.sleep(0.2)
    raise SystemExit("no kpui program on the AT-SPI bus")


def describe(node):
    parts = [node.get_role_name(), repr(node.get_name())]
    states = node.get_state_set()
    for state in (Atspi.StateType.CHECKED, Atspi.StateType.FOCUSED, Atspi.StateType.FOCUSABLE):
        if states.contains(state):
            parts.append(state.value_nick)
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
    parser.add_argument("--lines", type=int, default=200)
    parser.add_argument("--press", action="append", default=[])
    parser.add_argument("--set", action="append", default=[])
    args = parser.parse_args()
    app = application()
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
    out = []
    walk(app, 0, out, args.lines)
    print("\n".join(out))


main()
