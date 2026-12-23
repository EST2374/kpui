-- The kpui shell in Hyprland: started with the session, and its commands on keys. An example
-- to copy from into ~/.config/hypr/hyprland.lua; the keys are only a suggestion.
local shell = "~/.local/bin/kpui-shell"
local msg = shell .. " msg "

hl.on("hyprland.start", function () hl.exec_cmd(shell .. " --wallpaper") end)

-- Should the lock screen crash, the one started after it may take over the locked session.
hl.config({ misc = { allow_session_lock_restore = true } })

hl.bind("SUPER + Space", hl.dsp.exec_cmd(msg .. "launcher"))
hl.bind("SUPER + period", hl.dsp.exec_cmd(msg .. "emoji"))
hl.bind("SUPER + V", hl.dsp.exec_cmd(msg .. "clipboard"))
hl.bind("SUPER + A", hl.dsp.exec_cmd(msg .. "notifications"))
hl.bind("SUPER + X", hl.dsp.exec_cmd(msg .. "home"))
hl.bind("SUPER + SHIFT + W", hl.dsp.exec_cmd(msg .. "wallpapers"))
hl.bind("SUPER + Escape", hl.dsp.exec_cmd(msg .. "session"))
-- Letting go of SUPER takes the window; Tab goes on while the switcher is open.
hl.bind("SUPER + Tab", hl.dsp.exec_cmd(msg .. "windows"))
hl.bind("SUPER + SHIFT + Tab", hl.dsp.exec_cmd(msg .. "windows-back"))
hl.bind("SUPER + comma", hl.dsp.exec_cmd(msg .. "settings"))
hl.bind("SUPER + SHIFT + C", hl.dsp.exec_cmd(msg .. "color-picker"))
hl.bind("SUPER + L", hl.dsp.exec_cmd(msg .. "lock"))

hl.bind("Print", hl.dsp.exec_cmd(msg .. "screenshot"))
hl.bind("SHIFT + Print", hl.dsp.exec_cmd(msg .. "screenshot-region"))
hl.bind("SUPER + S", hl.dsp.exec_cmd(msg .. "screenshot-copy"))
hl.bind("SUPER + Print", hl.dsp.exec_cmd(msg .. "screenshot-annotate"))

-- These also work while the screen is locked, and repeat while the key is held.
hl.bind("XF86AudioRaiseVolume", hl.dsp.exec_cmd(msg .. "volume-up"), { locked = true, repeating = true })
hl.bind("XF86AudioLowerVolume", hl.dsp.exec_cmd(msg .. "volume-down"), { locked = true, repeating = true })
hl.bind("XF86AudioMute", hl.dsp.exec_cmd(msg .. "volume-mute"), { locked = true })
hl.bind("XF86AudioMicMute", hl.dsp.exec_cmd(msg .. "mic-mute"), { locked = true })
hl.bind("XF86AudioPlay", hl.dsp.exec_cmd(msg .. "play-pause"), { locked = true })
hl.bind("XF86AudioNext", hl.dsp.exec_cmd(msg .. "next"), { locked = true })
hl.bind("XF86AudioPrev", hl.dsp.exec_cmd(msg .. "previous"), { locked = true })
hl.bind("XF86MonBrightnessUp", hl.dsp.exec_cmd(msg .. "brightness-up"), { repeating = true })
hl.bind("XF86MonBrightnessDown", hl.dsp.exec_cmd(msg .. "brightness-down"), { repeating = true })
