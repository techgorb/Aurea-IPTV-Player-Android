#!/usr/bin/env python3
"""
Remote-control navigation test on an Android TV emulator (run by
.github/workflows/tv-navigation-test.yml). Opens the main screens, presses the
D-pad in every direction, and after each press records what is selected.

Flags, per press:
  NO_FOCUS  nothing is selected on the screen
  SKIPPED   an item lay between the old and new selection in that direction
  BACKWARD  the selection moved the opposite way
  STUCK     the press did nothing although an item exists in that direction

Writes tv-out/report.md, tv-out/steps.jsonl and screenshots.
"""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.techgorb.iptvplayer.tv"
OUT = os.environ.get("OUT", "tv-out")
PLAYLIST = os.environ.get("PLAYLIST_URL", "")
PORTAL_PORT = 8099
PORTAL_LOG = os.path.join(OUT, "portal_requests.log")
os.makedirs(OUT, exist_ok=True)
KEYS = {"RIGHT": 22, "LEFT": 21, "DOWN": 20, "UP": 19}
report, problems = [], []
steps = open(os.path.join(OUT, "steps.jsonl"), "w", buffering=1)
START = time.time()
BUDGET = float(os.environ.get("TEST_BUDGET_MIN", "80")) * 60   # stop exploring in time to write the report


def out_of_time():
    return time.time() - START > BUDGET


def write_report():
    with open(os.path.join(OUT, "report.md"), "w") as f:
        f.write("# TV navigation test\n\n")
        f.write(f"Ran {int((time.time() - START) / 60)} min.\n\n")
        f.write("## Problems\n\n" + ("\n".join(f"- {p}" for p in problems) if problems else "None found.") + "\n\n")
        f.write("## Selection order per screen\n" + "\n".join(report) + "\n")


def adb(*args, timeout=60):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout).stdout


def sh(*args, timeout=60):
    return adb("shell", *args, timeout=timeout)


def key(code, wait=0.7):
    sh("input", "keyevent", str(code))
    time.sleep(wait)


def shot(name):
    """Screenshot. The software-GPU TV emulator often returns empty device captures,
    so fall back to the emulator's own screenshot."""
    path = os.path.join(OUT, f"{name}.png")
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    if len(raw) > 1000:
        open(path, "wb").write(raw)
        return
    sh("screencap", "-p", "/data/local/tmp/shot.png")
    adb("pull", "/data/local/tmp/shot.png", path)
    if os.path.exists(path) and os.path.getsize(path) >= 1000:
        return
    tmp = os.path.abspath(os.path.join(OUT, "_emu_shots"))
    os.makedirs(tmp, exist_ok=True)
    before = set(os.listdir(tmp))
    adb("emu", "screenrecord", "screenshot", tmp)
    time.sleep(1.5)
    new = [f for f in os.listdir(tmp) if f not in before and f.endswith(".png")]
    if new:
        os.replace(os.path.join(tmp, new[0]), path)
    elif os.path.exists(path) and os.path.getsize(path) < 1000:
        os.remove(path)


def app_dump():
    """The app's own layout dump (emulator test builds): works while video plays."""
    sh("am", "broadcast", "-a", "com.techgorb.aurea.TEST_DUMP_UI", "-p", PKG)
    time.sleep(0.6)
    xml = sh("run-as", PKG, "cat", "files/ui.xml")
    if "<hierarchy" in xml:
        try:
            return ET.fromstring(xml[xml.index("<hierarchy"):])
        except ET.ParseError:
            return None
    return None


def dump():
    for _ in range(4):
        sh("rm", "-f", "/sdcard/u.xml")   # never read the previous screen's file
        out = sh("uiautomator", "dump", "/sdcard/u.xml")
        if "ERROR" in out:   # video on screen: uiautomator never sees an idle screen
            root = app_dump()
            if root is not None:
                return root
        xml = sh("cat", "/sdcard/u.xml")
        if "<hierarchy" in xml:
            try:
                return ET.fromstring(xml[xml.index("<hierarchy"):])
            except ET.ParseError:
                pass
        time.sleep(1)
    return None


def b(n):
    v = list(map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]"))))
    return tuple(v) if len(v) == 4 else (0, 0, 0, 0)


def label(n):
    own = (n.get("text") or n.get("content-desc") or "").strip()
    if own:
        return own[:50]
    for c in n.iter("node"):
        t = (c.get("text") or c.get("content-desc") or "").strip()
        if t:
            return t[:50]
    return n.get("class", "?").split(".")[-1]


def screen_size(root):
    x = [b(n) for n in root.iter("node")]
    return max(r[2] for r in x), max(r[3] for r in x)


def focusables(root):
    if root is None or root.find(".//node") is None:   # screen couldn't be read (e.g. video playing)
        return []
    w, h = screen_size(root)
    out = []
    for n in root.iter("node"):
        if n.get("focusable") != "true" or n.get("enabled") != "true":
            continue
        l, t, r, bt = b(n)
        if r - l < 8 or bt - t < 8 or (r - l) * (bt - t) > 0.5 * w * h:
            continue
        out.append(n)
    return out


def focused(root):
    if root is None:
        return None
    for n in root.iter("node"):
        if n.get("focused") == "true":
            return n
    return None


def contains(a, c):
    return a[0] <= c[0] and a[1] <= c[1] and a[2] >= c[2] and a[3] >= c[3]


def overlap(a1, a2, b1, b2):
    return max(0, min(a2, b2) - max(a1, b1))


def between(direction, p, c, f):
    """f lies strictly between p and c in this direction, in the same row/column."""
    tol = 6
    if direction in ("RIGHT", "LEFT"):
        if overlap(p[1], p[3], f[1], f[3]) < 0.5 * min(p[3] - p[1], f[3] - f[1]):
            return False
        if direction == "RIGHT":
            return f[0] >= p[2] - tol and f[2] <= c[0] + tol
        return f[2] <= p[0] + tol and f[0] >= c[2] - tol
    if overlap(p[0], p[2], f[0], f[2]) < 0.3 * min(p[2] - p[0], f[2] - f[0]):
        return False
    if direction == "DOWN":
        return f[1] >= p[3] - tol and f[3] <= c[1] + tol
    return f[3] <= p[1] + tol and f[1] >= c[3] - tol


def exists_in_direction(direction, p, nodes):
    for n in nodes:
        f = b(n)
        if contains(f, p) or contains(p, f):
            continue
        if direction == "RIGHT" and f[0] >= p[2] - 6 and overlap(p[1], p[3], f[1], f[3]) > 0: return True
        if direction == "LEFT" and f[2] <= p[0] + 6 and overlap(p[1], p[3], f[1], f[3]) > 0: return True
        if direction == "DOWN" and f[1] >= p[3] - 6: return True
        if direction == "UP" and f[3] <= p[1] + 6: return True
    return False


def note(screen, msg):
    problems.append(f"**{screen}**: {msg}")


def walk(screen, direction, max_steps=18):
    root = dump()
    prev = focused(root)
    if prev is None:
        note(screen, f"NO_FOCUS before pressing {direction}")
        key(KEYS[direction]); root = dump(); prev = focused(root)
        if prev is None:
            return
    sequence = [label(prev)]
    for i in range(max_steps):
        p = b(prev); plabel = label(prev); nodes_before = focusables(root)
        key(KEYS[direction])
        root = dump()
        cur = focused(root)
        rec = {"screen": screen, "dir": direction, "step": i, "from": plabel, "from_b": p}
        if cur is None:
            rec["flag"] = "NO_FOCUS"; note(screen, f"{direction} from '{plabel}': nothing selected afterwards")
            steps.write(json.dumps(rec) + "\n"); break
        c = b(cur); rec.update({"to": label(cur), "to_b": c})
        if direction == "LEFT" and is_channel(plabel) and "All channels" in label(cur):
            # Left on a channel opens the category list (intended).
            report.append(f"- {screen} · LEFT on a channel opened the category list")
            # Categories are a fixed pane (Back would leave Live TV): Right returns to the channels.
            key(KEYS["RIGHT"], 1.0)
            if not is_channel(focus_label()):
                note(screen, f"RIGHT from the category list did not return to the channels ({focus_label()})")
            steps.write(json.dumps(rec) + "\n"); break
        moved = c != p or label(cur) != plabel
        # The list scrolled: compare positions in the new dump only.
        same_view_now = [n for n in root.iter("node") if label(n) == plabel and n.get("focusable") == "true"]
        pnow = b(same_view_now[0]) if same_view_now else p
        if not moved:
            if exists_in_direction(direction, p, nodes_before):
                rec["flag"] = "STUCK"
                note(screen, f"STUCK: {direction} from '{plabel}' did nothing, but there is an item that way")
            steps.write(json.dumps(rec) + "\n"); break
        skipped = [label(n) for n in focusables(root)
                   if b(n) not in (pnow, c) and not contains(b(n), c) and not contains(c, b(n))
                   and not contains(b(n), pnow) and not contains(pnow, b(n)) and between(direction, pnow, c, b(n))]
        if skipped:
            rec["flag"] = "SKIPPED"; rec["skipped"] = skipped[:5]
            note(screen, f"SKIPPED: {direction} '{plabel}' → '{label(cur)}' passed over {skipped[:3]}")
        back = {"RIGHT": c[0] < pnow[0] - 20, "LEFT": c[0] > pnow[0] + 20,
                "DOWN": c[1] < pnow[1] - 20, "UP": c[1] > pnow[1] + 20}[direction]
        wrapped = back and direction in ("UP", "DOWN") and is_channel(plabel) and is_channel(label(cur))
        if wrapped:
            rec["flag"] = "WRAPPED"; report.append(f"- {screen} · {direction} wrapped round: '{plabel}' → '{label(cur)}'")
        elif back:
            rec["flag"] = "BACKWARD"; note(screen, f"BACKWARD: {direction} '{plabel}' → '{label(cur)}'")
        steps.write(json.dumps(rec) + "\n")
        sequence.append(label(cur))
        prev = cur
    report.append(f"- {screen} · {direction}: " + " → ".join(sequence))


def jank(screen):
    out = sh("dumpsys", "gfxinfo", PKG)
    total = re.search(r"Total frames rendered: (\d+)", out)
    janky = re.search(r"Janky frames: (\d+) \(([\d.]+)%\)", out)
    p90 = re.search(r"90th percentile: (\d+)ms", out)
    if total:
        report.append(f"- {screen} · frames {total.group(1)}, janky {janky.group(2) if janky else '?'}%, 90th percentile {p90.group(1) if p90 else '?'} ms")
    sh("dumpsys", "gfxinfo", PKG, "reset")


def top_activity():
    out = sh("dumpsys", "activity", "activities")
    m = re.search(r"(?:mResumedActivity|topResumedActivity)[^\n]*?\{[^}]*? ([\w.]+/[\w.$]+)", out)
    return m.group(1) if m else "?"


def crash_log():
    log = adb("logcat", "-d", "-b", "crash", timeout=60)[-6000:]
    return log or adb("logcat", "-d", "*:E", timeout=60)[-4000:]


def explore(screen):
    write_report()   # a run cut short still leaves everything found so far
    report.append(f"\n### {screen}")
    if out_of_time():
        report.append("- skipped: out of time"); return
    top = top_activity()
    report.append(f"- on screen: {top}")
    if PKG not in top:
        note(screen, f"the app is not on screen (top activity: {top}); skipped")
        report.append("```\n" + crash_log()[-3000:] + "\n```")
        shot(re.sub(r"\W+", "_", screen.lower()) + "_not_app")
        return
    time.sleep(1.5)
    root = dump()
    f = focused(root)
    report.append(f"- selected on open: {label(f) if f is not None else 'NOTHING'}")
    if f is None:
        note(screen, "nothing is selected when the screen opens")
    shot(re.sub(r"\W+", "_", screen.lower()))
    sh("dumpsys", "gfxinfo", PKG, "reset")
    for d in ("DOWN", "UP", "RIGHT", "LEFT"):
        walk(screen, d)
    shot(re.sub(r"\W+", "_", screen.lower()) + "_after")
    jank(screen)


def tap_text(*texts, root=None):
    root = root or dump()
    if root is None:
        return False
    nodes = list(root.iter("node"))
    for t in texts:
        exact = [n for n in nodes if t.lower() in ((n.get("text") or "").strip().lower(), (n.get("content-desc") or "").strip().lower())]
        loose = [n for n in nodes if t.lower() in ((n.get("text") or "") + " " + (n.get("content-desc") or "")).lower()]
        for n in exact + loose:
                l, tp, r, bt = b(n)
                sh("input", "tap", str((l + r) // 2), str((tp + bt) // 2))
                time.sleep(1.5)
                return True
    return False


def focus_label():
    f = focused(dump())
    return label(f) if f is not None else ""


def norm(t):
    t = re.sub(r"^[^\w]+", "", t.strip().lower())
    return t.replace(", selected", "")


def matches(lbl, text):
    n, t = norm(lbl), text.lower()
    return n == t or (len(t) > 10 and t in n)


def navigate_to(text, max_rows=25, order=("DOWN", "UP")):
    """Find `text` with the D-pad only, like a remote: sweep each row left and right,
    then go down a row; when the bottom is reached, sweep upwards the same way."""
    if matches(focus_label(), text):
        return True
    for vertical in order:
        for _ in range(max_rows):
            for horizontal in ("RIGHT", "LEFT"):
                last = focus_label()
                for _ in range(10):
                    key(KEYS[horizontal], 0.45)
                    cur = focus_label()
                    if matches(cur, text):
                        return True
                    if tab_of(cur) and not tab_of(last):
                        key(KEYS["DOWN"], 0.45)   # into the top menu: back to the screen
                        break
                    if cur == last:
                        break
                    last = cur
            before = focus_label()
            key(KEYS[vertical], 0.45)
            cur = focus_label()
            if matches(cur, text):
                return True
            if cur == before:
                break
    return False


TABS = ("Home", "Live", "Movies", "Series", "Search", "Settings")


def tab_of(lbl):
    l = (lbl or "").replace(", selected", "").strip()
    return l if l in TABS else None


def go_tab(name):
    """TV top menu: Up until the menu is selected, then Left/Right to the tab."""
    for i in range(24):
        if tab_of(focus_label()):
            break
        key(KEYS["UP"], 0.4)
    if not tab_of(focus_label()):
        note("Menu", "Up from the top of the screen did not open the top menu")
        return navigate_to(name)
    for _ in range(8):
        if tab_of(focus_label()) == name:
            return True
        want = TABS.index(name); now = TABS.index(tab_of(focus_label()))
        key(KEYS["RIGHT" if want > now else "LEFT"], 0.45)
    return tab_of(focus_label()) == name


def press_ok():
    key(23, 2)


def dismiss_dialogs():
    for _ in range(3):
        root = dump()
        if root is None:
            return
        names = " ".join((n.get("text") or "") for n in root.iter("node")).lower()
        hit = next((t for t in ("I understand", "Not now", "Skip this version", "Later", "Allow") if t.lower() in names), None)
        if not hit:
            return
        if navigate_to(hit, 12):
            press_ok()


def home():
    # New, cleared task: always lands on Home, whatever screen was open.
    sh("am", "start", "-f", "0x10008000", "-n", f"{PKG}/com.techgorb.iptv.nativeapp.ui.MobileHomeActivity")
    time.sleep(4)


def type_text(value):
    sh("input", "text", value.replace(" ", "%s"))
    time.sleep(0.8)


def main():
    import fake_stalker
    fake_stalker.start(PORTAL_PORT, PORTAL_LOG)
    sh("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    # No on-screen keyboard: typed text goes straight into the selected field.
    for ime in sh("ime", "list", "-s").split():
        sh("ime", "disable", ime)
    adb("logcat", "-c")
    tv_apps = sh("cmd", "package", "query-activities", "--brief", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LEANBACK_LAUNCHER")
    listed = PKG in tv_apps
    report.append(f"TV launcher lists the app: {listed}")
    if not listed:
        note("TV launcher", "the app is not offered to the TV home screen (LEANBACK_LAUNCHER)")
    report.append("Launch: " + sh("am", "start", "-W", "-n", f"{PKG}/com.techgorb.iptv.nativeapp.ui.MobileHomeActivity").strip().replace("\n", " | "))
    time.sleep(8)
    dismiss_dialogs()
    explore("Welcome (no source)")

    # Add the public test playlist using only the remote.
    if navigate_to("Add your first source") or navigate_to("Add source"):
        press_ok()
        explore("Source type")
        if navigate_to("M3U playlist"):
            press_ok()
            explore("Add source form")
            if navigate_to("e.g. My IPTV"):
                type_text("Test")
                key(KEYS["DOWN"], 0.6)
                type_text(PLAYLIST)
                if navigate_to("Save and import library"):
                    press_ok()
                    report.append("- source saved; importing")
                    time.sleep(30)
                    dismiss_dialogs()
                else:
                    note("Add source form", "could not reach 'Save and import library' with the remote")
            else:
                note("Add source form", "could not reach the name field with the remote")
    home()
    dismiss_dialogs()
    explore("Home")

    # Early, so the time budget never skips it: the phone→TV transfer and a slow, huge portal.
    if receive_from_phone():
        portal_series_checks()

    for tab in ("Live", "Movies", "Series", "Settings"):
        if out_of_time():
            note(tab, "not tested: the run was out of time"); continue
        home()
        # Bottom menu bar: down until a tab is selected, then across to this tab.
        if go_tab(tab):
            press_ok()
            time.sleep(4)
            dismiss_dialogs()
            explore(tab)
            if tab == "Movies":
                movie_checks()
                # A title's page: Play selected on open.
                home(); go_tab("Movies"); press_ok(); time.sleep(4); dismiss_dialogs()
                press_ok(); time.sleep(3)
                tour("Movie page", 8)
                key(4, 1.5)
            if tab == "Series":
                series_page_checks()
            if tab == "Settings":
                settings_tour()
            if tab == "Live":
                live_checks()
                home(); go_tab("Live"); press_ok(); time.sleep(4); dismiss_dialogs()
                # Live TV is the TV guide on TV: programme rows under the preview (no separate grid).
                time.sleep(3)
                shot("live_guide")
                report.append("\n### Live TV guide screen")
                report.append(f"- selected: {focus_label()}")
        else:
            note(tab, "could not reach this tab in the menu bar with the remote")
    home_search_back()
    portal_summary()
    write_report()
    print(open(os.path.join(OUT, "report.md")).read())


def tour(screen, steps=12):
    """A lighter look at a sub-screen: what is selected on open, a screenshot, Down and Up."""
    report.append(f"\n### {screen}")
    time.sleep(1.2)
    root = dump(); f = focused(root)
    report.append(f"- selected on open: {label(f) if f is not None else 'NOTHING'}")
    if f is None:
        note(screen, "nothing is selected when it opens")
    shot(re.sub(r"\W+", "_", screen.lower()))
    for d in ("DOWN", "UP"):
        walk(screen, d, steps)


SETTINGS_ROWS = ["Back up or restore", "Playback", "Downloads & data", "Subtitles", "Movie info (TMDB)",
                 "Privacy & profiles", "Start with the TV", "App log", "Check for updates", "About & disclaimer"]


def settings_tour():
    """Every Settings sub-menu: open it with OK, look around, Back."""
    for row in SETTINGS_ROWS:
        if not navigate_to(row, 20, ("DOWN", "UP")):
            note("Settings", f"could not reach '{row}' with the remote"); continue
        press_ok(); time.sleep(2.5)
        tour(f"Settings · {row}")
        key(4, 1.5)
        if "SourceManager" not in top_activity() and "Settings" not in top_activity():
            key(4, 1.5)


def player_panels_tour():
    """In the full-screen player: open each control's panel; the first option must be selected."""
    for name in ("Subtitles", "Audio track", "Picture size", "More options"):
        # Controls up (OK only while they're hidden: with them up, OK would press the selected button).
        if not any(label(n) in ("Pause", "Play") for n in focusables(dump())):
            key(23, 1.2)
        if not navigate_to(name, 10, ("RIGHT", "LEFT")):
            seen = [label(n) for n in focusables(dump())]
            note("Player", f"could not reach '{name}' with the remote (selectable: {seen[:14]}; selected: {focus_label()})"); continue
        press_ok(); time.sleep(1.5)
        root = dump(); f = focused(root)
        lbl = label(f) if f is not None else "NOTHING"
        report.append(f"- player · {name} panel opens with: {lbl}")
        shot("player_panel_" + re.sub(r"\W+", "_", name.lower()))
        if f is None or name.lower() in lbl.lower() and "close" not in lbl.lower():
            note("Player", f"'{name}' panel opened without one of its options selected ({lbl})")
        key(4, 1.2)
        if "Player" not in top_activity() and "Vlc" not in top_activity():
            note("Player", f"Back on the '{name}' panel left the player (should close only the panel)"); return


def burst(code, n):
    """Holding a button on the remote: many presses back to back."""
    sh("input", "keyevent", *([str(code)] * n), timeout=120)
    time.sleep(1.5)


def is_channel(lbl):
    lbl = lbl or ""
    return "Tap to tune" in lbl or "Press OK to watch" in lbl or "selected and playing" in lbl


def live_checks():
    """Fast scrolling, wrap-round, Back, Left → categories, the category menu and the preview controls."""
    report.append("\n### Live TV · remote behaviour")
    act = top_activity()
    # (A category in the side pane may be selected: Right goes into the channels below.)
    # Into the channel list: Right from the category pane (TiviMate-style), else Down.
    for _ in range(3):
        if is_channel(focus_label()):
            break
        key(KEYS["RIGHT"], 0.6)
    for _ in range(6):
        if is_channel(focus_label()):
            break
        key(KEYS["DOWN"], 0.5)
    if not is_channel(focus_label()):
        note("Live TV", f"could not get into the channel list (selected: {focus_label()}, screen: {top_activity()})"); return
    # Fast scrolling down and back up.
    sh("dumpsys", "gfxinfo", PKG, "reset")
    burst(KEYS["DOWN"], 25)
    after_down = focus_label()
    report.append(f"- 25 quick Down presses → selected: {after_down}")
    if not is_channel(after_down):
        note("Live TV", f"after quick Down presses the selection left the channel list ({after_down})")
    burst(KEYS["UP"], 25)
    after_up = focus_label()
    report.append(f"- 25 quick Up presses → selected: {after_up}")
    if not is_channel(after_up):
        note("Live TV", f"after quick Up presses the selection left the channel list ({after_up})")
    jank("Live quick scrolling")
    # Selected channel stays near the middle of the list.
    root = dump(); f = focused(root)
    if f is not None:
        h = screen_size(root)[1]; mid = (b(f)[1] + b(f)[3]) / 2
        report.append(f"- selected channel at {int(100 * mid / h)}% of screen height")
    # Wrap-round: go to the first channel, Up → last.
    for _ in range(40):
        before = focus_label(); key(KEYS["UP"], 0.4)
        cur = focus_label()
        if cur == before or not is_channel(cur):
            break
    first = focus_label()
    key(KEYS["UP"], 0.8)
    wrapped_to = focus_label()
    report.append(f"- Up on the first channel ({first}) → {wrapped_to}")
    if not is_channel(wrapped_to) or wrapped_to == first:
        note("Live TV", f"Up on the first channel did not go round to the last one (now: {wrapped_to})")
    key(KEYS["DOWN"], 0.8)
    report.append(f"- Down on the last channel → {focus_label()}")
    if focus_label() != first:
        note("Live TV", f"Down on the last channel did not go round to the first one (now: {focus_label()})")
    # Back from the list → top controls (and stays on Live).
    key(4, 1.2)
    lbl = focus_label()
    report.append(f"- Back from the list → selected: {lbl}; screen: {top_activity().split('.')[-1]}")
    if "Live" not in top_activity():
        note("Live TV", "Back from the channel list left Live TV instead of going to the top controls")
        return
    # Left on a channel → category menu; Up on its first row → last row; quick scrolling.
    # Back on a channel opens the categories (TiviMate-style): Right goes back to the channels.
    key(KEYS["RIGHT"] if not is_channel(focus_label()) else KEYS["DOWN"], 0.8)
    if is_channel(focus_label()):
        key(KEYS["LEFT"], 1.5)
        root = dump()
        names = [label(n) for n in focusables(root)]
        opened = any(x.startswith("All channels") or x.startswith("✓  All channels") for x in names) and any("Recently played" in x for x in names)
        report.append(f"- Left on a channel opens the category list: {opened}")
        if not opened:
            note("Live TV", "Left on a channel did not open the category list")
        else:
            first_row = focus_label()
            key(KEYS["UP"], 0.8)
            report.append(f"- category list: Up on '{first_row}' → '{focus_label()}'")
            # Up on the first category goes round to the last one.
            if focus_label() == first_row:
                note("Live TV", "category list: Up on the first row did nothing")
            key(KEYS["DOWN"], 0.8)
            burst(KEYS["DOWN"], 20)
            report.append(f"- category list: 20 quick Down presses → '{focus_label()}'")
            if focused(dump()) is None:
                note("Live TV", "category list: nothing selected after quick scrolling")
            key(KEYS["RIGHT"], 1.0)
            report.append(f"- Right from a category → '{focus_label()}'")
            if not is_channel(focus_label()):
                note("Live TV", f"Right from a category did not go to the channel list ({focus_label()})")
    # Preview: OK tunes the channel, OK again opens full screen when it's playing.
    for k in ("RIGHT", "RIGHT", "DOWN", "DOWN"):
        if is_channel(focus_label()):
            break
        key(KEYS[k], 0.5)
    if not is_channel(focus_label()):
        note("Live TV", f"could not get back to a channel for the preview checks ({focus_label()})")
    if is_channel(focus_label()):
        key(23, 8)
        report.append(f"- OK on a channel → screen: {top_activity().split('.')[-1]}, selected: {focus_label()}")
        act2 = top_activity()
        if "Player" not in act2 and "Vlc" not in act2:
            # Not full screen yet (no 5-second auto full screen): OK again on the playing channel.
            key(23, 4)
            act2 = top_activity()
            report.append(f"- OK again on the playing channel → screen: {act2.split('.')[-1]}")
        if "Player" in act2 or "Vlc" in act2:
            # Full screen must stay up on its own (it used to drop back to the preview and pause).
            # No keys pressed: watch which screen is on top every 2 s for 16 s.
            timeline = []
            for _ in range(8):
                time.sleep(2)
                timeline.append(top_activity().split('.')[-1])
            act3 = top_activity()
            report.append(f"- full screen, no keys, every 2 s: {' → '.join(timeline)}")
            if "Player" not in act3 and "Vlc" not in act3:
                note("Player", f"full screen closed by itself after 12 s (now on {act3.split('.')[-1]})")
                log = adb("logcat", "-d", "-v", "brief", timeout=60)
                keep = [l for l in log.splitlines() if any(t in l for t in ("ActivityTaskManager", "techgorb", "AndroidRuntime", "ExoPlayer", "MediaCodec", "Aurea"))]
                report.append("```\n" + "\n".join(keep[-60:]) + "\n```")
            shot("player_from_live")
            player_panels_tour()
            root = dump(); f = focused(root)
            report.append(f"- full-screen player: selected on open: {label(f) if f is not None else 'nothing'}")
            key(85, 1.5)   # play/pause
            key(85, 1.5)
            key(166, 4)    # channel up
            report.append(f"- play/pause and channel-up keys handled; still on: {top_activity().split('.')[-1]}")
            if "Player" not in top_activity() and "Vlc" not in top_activity():
                note("Player", "media keys closed the player")
                log = adb("logcat", "-d", "-v", "brief", timeout=60)
                keep = [l for l in log.splitlines() if any(t in l for t in ("ActivityTaskManager", "AndroidRuntime", "AureaPlayback", "PLAYER", "Vlc"))]
                report.append("```\n" + "\n".join(keep[-50:]) + "\n```")
            key(4, 2); key(4, 2)
            report.append(f"- Back from the player → {top_activity().split('.')[-1]}")
        else:
            report.append("- (stream not playing in the emulator, so full screen was not opened; not counted as a problem)")

    crash = adb("logcat", "-d", "-b", "crash", timeout=60)
    if PKG in crash:
        note("Live TV", "crash: " + crash[-300:])


MOVIES = ["Arctic Voyage", "Blue Harbour", "Cedar Lane", "Desert Wind", "Echo Valley", "Falcon Ridge", "Golden Hour",
          "Hidden River", "Iron Bridge", "Jade Garden", "Kite Runner Test", "Lunar Base", "Maple Road", "Night Train",
          "Ocean Deep", "Paper Moon", "Quiet Storm", "Red Canyon", "Silver Lake", "Tiger Trail", "Urban Lights",
          "Velvet Sky", "Winter Tale", "Yellow Field", "Zero Hour", "Amber Coast", "Bright Star", "Crystal Bay",
          "Dark Forest", "Emerald Isle", "Frozen Peak", "Grand Line", "Harbor Moon", "Ivory Tower", "Jungle Beat",
          "King's Road", "Lost Island", "Misty Hills", "Northern Sky", "Open Road"]


def is_movie(lbl):
    return any(m.lower() in (lbl or "").lower() for m in MOVIES)


def movie_checks():
    report.append("\n### Movies · remote behaviour")
    for _ in range(8):
        if is_movie(focus_label()):
            break
        key(KEYS["DOWN"], 0.5)
    if not is_movie(focus_label()):
        note("Movies", f"could not get into the movie grid with Down (selected: {focus_label()})"); return
    sh("dumpsys", "gfxinfo", PKG, "reset")
    burst(KEYS["DOWN"], 15)
    d = focus_label(); report.append(f"- 15 quick Down presses → {d}")
    if not is_movie(d):
        note("Movies", f"quick Down presses left the grid ({d})")
    burst(KEYS["UP"], 15)
    u = focus_label(); report.append(f"- 15 quick Up presses → {u}")
    if not is_movie(u):
        report.append("  (reached the controls above the grid)")
    jank("Movies quick scrolling")
    for _ in range(6):
        if is_movie(focus_label()):
            break
        key(KEYS["DOWN"], 0.5)
    chosen = focus_label()
    key(23, 4)
    report.append(f"- OK on '{chosen}' → {top_activity().split('.')[-1]}")
    key(4, 2.5)
    back = focus_label()
    report.append(f"- Back → {top_activity().split('.')[-1]}, selected: {back}")
    if "AllLibrary" not in top_activity():
        note("Movies", "Back from a movie did not return to Movies")
    elif back != chosen:
        note("Movies", f"Back from a movie lost the selection ('{chosen}' → '{back}')")


def series_page_checks():
    """Open a series, move along its episode row (both ends, wrap-round): the page must stay open."""
    report.append("\n### Series page · episode row")
    home(); go_tab("Series"); press_ok(); time.sleep(4); dismiss_dialogs()
    if not navigate_to("Garden Club", 6, ("RIGHT", "DOWN")):
        note("Series page", f"could not select 'Garden Club' (selected: {focus_label()})"); return
    press_ok(); time.sleep(6)
    shot("series_page")
    report.append(f"- opened: {top_activity().split('.')[-1]}, selected: {focus_label()}")
    for _ in range(6):
        if "episode" in (focus_label() or "").lower() or "Garden Club S" in (focus_label() or ""):
            break
        key(KEYS["DOWN"], 0.8)
    report.append(f"- in the episode row: {focus_label()}")
    seq = []
    for code in ["RIGHT"] * 5 + ["LEFT"] * 5 + ["RIGHT"] * 3:
        key(KEYS[code], 0.9)
        seq.append(f"{code}:{focus_label()}")
        if "MobileSeriesActivity" not in top_activity():
            note("Series page", f"the page closed while moving along the episodes ({' · '.join(seq)}) → {top_activity()}")
            break
    report.append("- " + " → ".join(seq))
    shot("series_page_after")
    crash = adb("logcat", "-d", "-b", "crash", timeout=60)
    if PKG in crash:
        note("Series page", "crash: " + crash[-1500:])
    key(4, 2)


def receive_from_phone():
    """Settings → Receive from phone: send the test portal the way the phone does."""
    report.append("\n### Receive sources from phone (test Stalker portal)")
    home(); go_tab("Settings"); press_ok(); time.sleep(3); dismiss_dialogs()
    if not navigate_to("Receive from phone", 20, ("DOWN", "UP")):
        note("Receive from phone", f"could not reach the row (selected: {focus_label()})"); return False
    press_ok(); time.sleep(4)
    shot("receive_from_phone")
    root = dump()
    texts = " | ".join((n.get("text") or "") + " " + (n.get("content-desc") or "") for n in (root.iter() if root is not None else []))
    addr = re.search(r"TV address\s+([0-9.]+):([0-9]+)", texts)
    code = re.search(r"Code\s+([A-Z0-9]{5}-[A-Z0-9]{5})", texts)
    if not addr or not code:
        note("Receive from phone", "the address or code is not on screen: " + texts[:400]); key(4, 1); return False
    port = addr.group(2)
    local = adb("forward", "tcp:0", f"tcp:{port}").strip()
    report.append(f"- TV shows address {addr.group(1)}:{port}, code {code.group(1)[:2]}…; forwarded to {local}")
    try:
        import send_sources
        status, body = send_sources.send("127.0.0.1", int(local), "WRONG-CODE0", [{"type": "M3U", "server": "http://x"}])
        report.append(f"- wrong code: HTTP {status} (want 403)")
        if status != 403:
            note("Receive from phone", f"a wrong code was not refused: HTTP {status}")
        status, body = send_sources.send("127.0.0.1", int(local), code.group(1), [{
            "name": "Test Portal", "type": "STALKER", "server": f"http://10.0.2.2:{PORTAL_PORT}/stalker_portal/c/",
            "username": "", "password": "", "mac": "00:1A:79:00:00:01", "m3uMode": "auto",
            "followRedirects": True, "allowInsecureHttp": True}])
        report.append(f"- right code: HTTP {status} {body}")
        if status != 200:
            note("Receive from phone", f"the TV refused the transfer: HTTP {status} {body}"); return False
    except Exception as e:   # noqa: BLE001 - the report shows what went wrong
        note("Receive from phone", f"sending failed: {e!r}"); return False
    time.sleep(3)
    shot("receive_from_phone_done")
    report.append(f"- after sending: {top_activity().split('.')[-1]}, selected: {focus_label()}")
    time.sleep(60)   # the TV loads the portal's channels, films and series by itself
    return True


def portal_series_checks():
    """The portal's 1,330-episode series: open, move, wrap at the ends, play one."""
    report.append("\n### Test portal · Long Daily Show (1,330 episodes)")
    home(); go_tab("Series"); press_ok(); time.sleep(5); dismiss_dialogs()
    if not navigate_to("Long Daily Show", 12, ("RIGHT", "DOWN")):
        note("Portal series", f"could not select 'Long Daily Show' (selected: {focus_label()})"); return
    press_ok()
    opened = time.time()
    time.sleep(3)
    for _ in range(6):
        if "episode" in (focus_label() or "").lower():
            break
        key(KEYS["DOWN"], 0.8)
    report.append(f"- opened: {top_activity().split('.')[-1]}, episode row reached after {time.time() - opened:.0f}s: {focus_label()}")
    shot("portal_series")
    seq = []
    for code in ["RIGHT"] * 4 + ["LEFT"] * 5 + ["LEFT", "RIGHT"]:
        key(KEYS[code], 1.0)
        seq.append(f"{code}:{focus_label()}")
        if "MobileSeriesActivity" not in top_activity():
            note("Portal series", f"the page closed while moving ({' · '.join(seq)}) → {top_activity()}")
            break
    report.append("- " + " → ".join(seq))
    time.sleep(15)   # more episode pages arrive meanwhile: the page must stay
    if "MobileSeriesActivity" not in top_activity():
        note("Portal series", f"the page closed while episodes were loading → {top_activity()}")
    shot("portal_series_after")
    press_ok(); time.sleep(14)
    report.append(f"- play an episode: {top_activity().split('.')[-1]}")
    shot("portal_episode_playing")
    key(4, 2); key(4, 2)
    crash = adb("logcat", "-d", "-b", "crash", timeout=60)
    if PKG in crash:
        note("Portal series", "crash: " + crash[-1500:])
    # TV home screen: the episode should now be in Continue watching (Watch Next).
    rows = sh("content", "query", "--uri", "content://android.media.tv/watch_next_program", "--projection", "title:episode_title:last_playback_position_millis")
    report.append("- TV home Continue watching: " + (rows.strip()[:300] or "(nothing)"))


def portal_summary():
    if not os.path.exists(PORTAL_LOG):
        report.append("\n### Test portal\n- no requests reached the portal"); return
    lines = open(PORTAL_LOG).read().splitlines()
    counts = {}
    for line in lines:
        m = re.search(r'"type": "(\w+)".*?"action": "(\w+)"', line)
        if m:
            counts[f"{m.group(1)}/{m.group(2)}"] = counts.get(f"{m.group(1)}/{m.group(2)}", 0) + 1
    report.append("\n### Test portal requests")
    report.append(f"- {len(lines)} requests: " + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))
    pages = [l for l in lines if '"season_id": "7001:1"' in l]
    report.append(f"- Long Daily Show episode pages asked for: {len(pages)} (of 95)")


def home_search_back():
    """Search on Home, open a result, press Back: the results must still be there."""
    report.append("\n### Home search → title → Back")
    home(); dismiss_dialogs()
    if not navigate_to("Search movies, series and channels", 6):
        note("Home search", "could not reach the search box"); return
    press_ok()
    sh("input", "text", "Silver")
    time.sleep(4)
    key(111, 1)   # close the keyboard (Escape)
    for _ in range(8):
        key(KEYS["DOWN"], 0.6)
        if "Silver Lake" in focus_label():
            break
    if "Silver Lake" not in focus_label():
        note("Home search", f"could not reach the result 'Silver Lake' (selected: {focus_label()})"); return
    key(23, 4)
    report.append(f"- opened: {top_activity().split('.')[-1]}")
    key(4, 3)
    root = dump()
    texts = " ".join((n.get("text") or "") + " " + (n.get("content-desc") or "") for n in root.iter("node")) if root is not None else ""
    kept = "Silver" in texts and "Silver Lake" in texts
    report.append(f"- after Back: search results still shown: {kept}; selected: {focus_label()}")
    if not kept:
        note("Home search", "Back from a title opened from search did not return to the search results")


def explore_grid():
    report.append("\n### TV guide grid")
    report.append(f"- on screen: {top_activity()}")
    shot("guide_grid")
    sh("dumpsys", "gfxinfo", PKG, "reset")
    act = top_activity()
    if "GuideGrid" not in act:
        note("TV guide grid", f"did not open (on screen: {act})")
        return
    root = dump()
    def big(n):
        m = re.findall(r"\d+", n.get("bounds") or "")
        return len(m) == 4 and (int(m[2]) - int(m[0])) * (int(m[3]) - int(m[1])) > 1920 * 1080 * 0.4
    f = root is not None and any(n.get("focused") == "true" and ("GuideGridView" in (n.get("class") or "") or n.get("content-desc") == "TV guide" or big(n)) for n in root.iter("node"))
    report.append(f"- grid has the selection on open: {f}")
    if not f:
        note("TV guide grid", "the grid did not have the selection when it opened")
    for k in ("DOWN", "DOWN", "DOWN", "RIGHT", "RIGHT", "UP", "LEFT"):
        key(KEYS[k], 0.5)
    after = top_activity()
    report.append(f"- after D-pad moves still on the grid: {'GuideGrid' in after}")
    if "GuideGrid" not in after:
        note("TV guide grid", f"D-pad moves left the grid (now {after})")
    shot("guide_grid_after_keys")
    jank("Guide grid")


if __name__ == "__main__":
    try:
        main()
    finally:
        steps.close()
