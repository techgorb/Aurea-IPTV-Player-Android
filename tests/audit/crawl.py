#!/usr/bin/env python3
"""
UI audit crawl, TV (remote) or phone (touch), on an emulator. Run by .github/workflows/ui-audit.yml.

The test build's own checker (debug/UiAudit.kt) watches every key press and every screen and
writes what looks wrong to files/audit.jsonl. This script only has to *use* the app widely:

  * adds sources directly (test hook), an M3U playlist and a pretend Stalker portal;
  * opens every screen (test hook) and every Settings page;
  * on TV presses Up/Down/Left/Right through each screen, then OK on every item it reached:
    a new screen or dialog is looked round and closed with Back; a switch is pressed twice so
    nothing is left changed; afterwards the selection must be back on the same item;
  * on the phone taps every item on each screen (and after scrolling), the same way;
  * opens a title's page, a series, the player and its panels.

Destructive items (delete, clear, sign out, restore…) are not pressed in the crawl; deleting
a source is checked once, at the end, on a source added for it.

Writes OUT/report.md (problems grouped by screen), OUT/audit.jsonl, OUT/crawl.jsonl, screenshots.
"""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

MODE = os.environ.get("MODE", "tv")
TV = MODE == "tv"
PKG = os.environ.get("PKG", "com.techgorb.iptvplayer.tv" if TV else "com.techgorb.iptvplayer.native")
OUT = os.environ.get("OUT", f"{MODE}-audit")
PLAYLIST = os.environ.get("PLAYLIST_URL", "")
PORTAL_PORT = 8099
BUDGET = float(os.environ.get("TEST_BUDGET_MIN", "100")) * 60
os.makedirs(OUT, exist_ok=True)
OUR_SCREENS = {"AppLockActivity", "DownloadsActivity", "HiddenContentActivity", "MobileAllLibraryActivity", "MobileBackupActivity",
               "MobileGuideGridActivity", "MobileHomeActivity", "MobileLibraryActivity", "MobileLiveActivity", "MobilePlayerActivity",
               "MobileSecurityActivity", "MobileSeriesActivity", "MobileSettingsActivity", "MobileSourceActivity",
               "MobileSourceManagerActivity", "MobileUsageActivity", "MobileVodDetailsActivity", "PersonActivity",
               "TrailerActivity", "VlcFallbackActivity", "ContinueFromHomeActivity"}
START = time.time()
KEYS = {"UP": 19, "DOWN": 20, "LEFT": 21, "RIGHT": 22}
OK, BACK = 23, 4
crawl_log = open(os.path.join(OUT, "crawl.jsonl"), "w", buffering=1)
notes = []          # crawl's own findings (screen, kind, detail)
visited = []        # screens looked at, in order
shots = 0

# Not pressed during the crawl: they delete, reset or leave something changed for good.
# Leaving the screen on purpose (its own Back, the menu tabs) is not an item to look into.
LEAVE = re.compile(r"^\W*(back|navigate up|close|cancel|done|home|home, selected|live|live, selected|movies|movies, selected|"
                   r"series|series, selected|favourites|favourites, selected|search|search, selected|settings|settings, selected)$", re.I)
DANGER = re.compile(r"(delete|remove|clear|erase|reset|sign out|log ?out|forget|restore|uninstall|"
                    r"factory|wipe|send to developer|check for updates|install|exit|quit|stop recording|"
                    r"cancel download|delete all|turn off app lock|set pin|change pin|lock now)", re.I)


def out_of_time():
    return time.time() - START > BUDGET


def adb(*args, timeout=60):
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def sh(*args, timeout=60):
    # adb joins the words into one command line on the device: quote each one, or a value
    # with a space ("Test playlist") is split and the rest of the extras are lost.
    import shlex
    return adb("shell", " ".join(shlex.quote(str(a)) for a in args), timeout=timeout)


def key(code, wait=0.6):
    sh("input", "keyevent", str(code))
    time.sleep(wait)


def broadcast(action, *extras):
    sh("am", "broadcast", "-a", action, "-p", PKG, *extras)


def note(screen, kind, detail):
    notes.append((screen, kind, detail))
    crawl_log.write(json.dumps({"screen": screen, "kind": kind, "detail": detail}) + "\n")


def shot(name):
    global shots
    if shots > 400:
        return
    shots += 1
    path = os.path.join(OUT, re.sub(r"[^\w.-]+", "_", name)[:80] + ".png")
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    if len(raw) > 1000:
        open(path, "wb").write(raw)
        return
    tmp = os.path.abspath(os.path.join(OUT, "_emu"))
    os.makedirs(tmp, exist_ok=True)
    before = set(os.listdir(tmp))
    adb("emu", "screenrecord", "screenshot", tmp)
    time.sleep(1.2)
    new = [f for f in os.listdir(tmp) if f not in before and f.endswith(".png")]
    if new:
        os.replace(os.path.join(tmp, new[0]), path)


def dump():
    """The app's own dump of every window (dialogs too); uiautomator as a fallback."""
    for _ in range(3):
        sh("run-as", PKG, "rm", "-f", "files/ui.xml")
        broadcast("com.techgorb.aurea.TEST_DUMP_UI")
        time.sleep(0.5)
        xml = sh("run-as", PKG, "cat", "files/ui.xml")
        if "<hierarchy" in xml:
            try:
                return ET.fromstring(xml[xml.index("<hierarchy"):])
            except ET.ParseError:
                pass
        time.sleep(0.6)
    for _ in range(2):
        sh("rm", "-f", "/sdcard/u.xml")
        sh("uiautomator", "dump", "/sdcard/u.xml")
        xml = sh("cat", "/sdcard/u.xml")
        if "<hierarchy" in xml:
            try:
                return ET.fromstring(xml[xml.index("<hierarchy"):])
            except ET.ParseError:
                pass
        time.sleep(1.0)
    # Nothing readable this time (the emulator was busy): an empty screen, never None, so the
    # crawl carries on instead of stopping with an error.
    return ET.Element("hierarchy")


def bounds(n):
    v = list(map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]"))))
    return tuple(v) if len(v) == 4 else (0, 0, 0, 0)


WORDY = re.compile(r"[A-Za-z0-9]")


def label(n):
    """The item's name: its own text, else its first text with letters or digits (a row's
    title, never its "›" arrow or an icon glyph), else any text."""
    own = (n.get("text") or n.get("content-desc") or "").strip()
    if own and WORDY.search(own):
        return own.replace("\n", " ")[:60]
    first = own
    for c in n.iter("node"):
        t = (c.get("text") or c.get("content-desc") or "").strip()
        if t and WORDY.search(t):
            return t.replace("\n", " ")[:60]
        first = first or t
    return first.replace("\n", " ")[:60] if first else n.get("class", "?").split(".")[-1]


def focused(root):
    """The selected item of the window in front. With a pop-up open the screen behind keeps
    its own selected row too; the pop-up's window comes later in the dump."""
    if root is None:
        return None
    found = [n for n in root.iter("node") if n.get("focused") == "true"]
    return found[-1] if found else None


def focused_count():
    root = dump()
    return 0 if root is None else sum(1 for n in root.iter("node") if n.get("focused") == "true")


def focus_label():
    f = focused(dump())
    return label(f) if f is not None else None


def top_activity():
    out = sh("dumpsys", "activity", "activities")
    m = re.search(r"(?:mResumedActivity|topResumedActivity)[^\n]*?\{[^}]*? ([\w.]+/[\w.$]+)", out)
    return m.group(1).split("/")[-1].split(".")[-1] if m else "?"


def window_count():
    """1 when the screen itself has the keys, 2 when a dialog / menu / sheet over it has them.
    (A toast or a snackbar never takes them, so it is not counted.)"""
    if focused_count() > 1:
        return 2   # a pop-up over the screen (each window has its own selected item)
    out = sh("dumpsys", "window", "windows")
    m = re.search(r"mCurrentFocus=Window\{([0-9a-f]+) [^ ]+ ([^}]+)\}", out)
    if not m:
        return 1
    focus_id, title = m.group(1), m.group(2)
    if PKG not in title:
        return 2   # another app's window (a system dialog, the keyboard picker…)
    # A dialog of ours carries the same title as its screen: tell them apart by which window
    # has the keys. The screen's own window is the one that belongs to the resumed activity.
    act = re.search(r"mFocusedApp=[^\n]*?\{[^}]*? ([\w.]+/[\w.$]+)", out)
    simple = act.group(1).split("/")[-1].split(".")[-1] if act else None
    main = None
    for block in re.split(r"\n\s*Window #\d+ ", out):
        h = re.match(r"Window\{([0-9a-f]+) [^ ]+ ([^}]+)\}", block)
        if not h or not simple or not h.group(2).endswith(simple):
            continue
        head = block[:4000]
        if "ty=BASE_APPLICATION" in head or "TYPE_BASE_APPLICATION" in head:
            main = h.group(1)
    if main is None:
        crawl_log.write(json.dumps({"window_count": "no main window found", "focus": title}) + "\n")
        return 1
    return 1 if focus_id == main else 2


def selectable_names():
    """The names of everything the remote can select on screen, and the selected one: a
    pop-up or panel (most Settings choices) adds new ones and takes the selection."""
    root = dump()
    if root is None:
        return (frozenset(), None)
    f = focused(root)
    return (frozenset(label(n) for n in root.iter("node") if n.get("focusable") == "true"),
            label(f) if f is not None else None)


def screen_state():
    names, sel = selectable_names()
    return (top_activity(), window_count(), names, sel)


def panel_opened(before, after):
    """Same screen, but the selection is now on an option that wasn't there before (a
    choice pop-up, a panel, a form opened in place)."""
    if len(before) < 4 or len(after) < 4 or not before[2]:
        return False
    new = after[2] - before[2]
    return after[3] is not None and after[3] in new


def opened(before, after):
    """Something new is on screen: another screen, or more windows (a dialog / sheet).
    Looked at twice, a second apart: a screen redrawing itself (a switch that reloads the
    page) briefly reads as something else, and Back would then leave the app."""
    def differs(a):
        return a[0] != "?" and (a[0] != before[0] or a[1] > before[1] or
                                (a[0] == before[0] and panel_opened(before, a)))
    if not differs(after):
        return False
    time.sleep(1.0)
    return differs(screen_state())


def is_back(before):
    """The screen we came from is in front again (nothing it opened is still showing)."""
    st = screen_state()
    return st[0] == before[0] and st[1] <= before[1] and not panel_opened(before, st)


def closed_itself(before, after):
    """OK on a choice closed the pop-up / panel it was in (the item itself went away)."""
    if after[0] == "?":
        return False
    return (after[0] == before[0] and after[1] < before[1]) or panel_opened(after, before)


def back_to(before, tries=3):
    """Back until the screen we came from is in front again (each Back is given time to land)."""
    for _ in range(tries):
        key(BACK, 0.8)
        for _ in range(6):
            st = screen_state()
            if st[0] == before[0] and st[1] <= before[1] and not panel_opened(before, st):
                return True
            time.sleep(0.5)
    return False


def ensure_app():
    """Back on the app's first screen if the crawl left it (Android blocks opening screens
    from the background, so the app must be in front for the test hook)."""
    if top_activity() in OUR_SCREENS:
        return True
    sh("am", "start", "-W", "-n", f"{PKG}/com.techgorb.iptv.nativeapp.ui.MobileHomeActivity")
    time.sleep(4)
    dismiss_first_run()
    return top_activity() in OUR_SCREENS


def app_alive():
    return PKG in sh("pidof", PKG) or bool(sh("pidof", PKG).strip())


def crash_check(where):
    log = adb("logcat", "-d", "-b", "crash", timeout=60)
    if PKG in log and "FATAL EXCEPTION" in log:
        note(where, "CRASH", log[-2500:])
        adb("logcat", "-b", "crash", "-c")
        return True
    if "ANR in " + PKG in adb("logcat", "-d", "-s", "ActivityManager:E", timeout=60):
        note(where, "ANR", "the app stopped responding")
        adb("logcat", "-c")
        return True
    return False


def audit(why):
    broadcast("com.techgorb.aurea.TEST_AUDIT", "--es", "why", why)
    time.sleep(0.4)


def close_leftovers(tries=4):
    """A pop-up left open by the previous page would sit over the next one: close it."""
    for _ in range(tries):
        if window_count() == 1:
            return
        key(BACK, 0.8)


def open_screen(cls, args=""):
    close_leftovers()
    ensure_app()
    extras = ["--es", "cls", cls] + (["--es", "args", args] if args else [])
    broadcast("com.techgorb.aurea.TEST_OPEN", *extras)
    time.sleep(3.5)
    dismiss_first_run()


def dismiss_first_run():
    """One-time tips and prompts (menu tip, what's new): close them so they don't hide screens."""
    for _ in range(3):
        root = dump()
        if root is None:
            return
        texts = [label(n) for n in root.iter("node") if n.get("clickable") == "true"]
        hit = next((t for t in texts if re.fullmatch(r"(Got it|OK|Not now|Later|Skip|Close|Continue|I understand|Accept|Agree|Allow)", t or "")), None)
        if not hit:
            return
        tap_label(hit) if not TV else (navigate_to(hit, 6, ("DOWN", "RIGHT", "UP", "LEFT")) and key(OK, 1.2))


def tap_label(text, root=None):
    root = root or dump()
    if root is None:
        return False
    for n in root.iter("node"):
        if label(n) == text and (n.get("clickable") == "true" or n.get("focusable") == "true"):
            l, t, r, b = bounds(n)
            sh("input", "tap", str((l + r) // 2), str((t + b) // 2))
            time.sleep(1.5)
            return True
    return False


def navigate_to(text, max_steps=30, order=("DOWN", "UP")):
    """Move the selection to the item labelled `text` (TV)."""
    for d in order:
        seen_same = 0
        last = None
        for _ in range(max_steps):
            cur = focus_label()
            if cur == text:
                return True
            if cur == last:
                seen_same += 1
                if seen_same >= 2:
                    break
            else:
                seen_same = 0
            last = cur
            key(KEYS[d], 0.45)
    return focus_label() == text


# ---------------------------------------------------------------- TV crawl

def walk(screen, direction, steps=14):
    """Press one way until nothing changes; the in-app checker judges each press."""
    labels = []
    last, same = None, 0
    for _ in range(steps):
        cur = focus_label()
        if cur is None:
            note(screen, "NO_FOCUS", f"nothing selected while pressing {direction}")
            key(KEYS[direction]); continue
        labels.append(cur)
        if cur == last:
            same += 1
            if same >= 2:
                break
        else:
            same = 0
        last = cur
        key(KEYS[direction], 0.5)
    return labels


def look_round(screen, steps=10):
    """Selection on open, a screenshot, then every direction."""
    time.sleep(0.8)
    f = focus_label()
    if f is None and TV:
        note(screen, "NO_FOCUS_ON_OPEN", "nothing is selected when it opens")
    shot(screen)
    audit(f"open {screen}")
    reached = []
    if TV:
        for d in ("DOWN", "UP", "RIGHT", "LEFT"):
            reached += walk(screen, d, steps)
        # Back to the top-left-ish start for the next phase.
    return list(dict.fromkeys(reached))


DEPTH = int(os.environ.get("DEPTH", "1"))


def press_and_return(screen, item, depth=0):
    """OK on an item; look at what it opened; come back; the selection must be on the item again."""
    before = screen_state()
    key(OK, 1.8)
    crash_check(f"{screen} › {item}")
    after = screen_state()
    crawl_log.write(json.dumps({"press": f"{screen} › {item}", "before": before[:2], "after": after[:2],
                                "new": sorted(after[2] - before[2])[:12]}) + "\n")
    if opened(before, after):
        sub = f"{screen} › {item}"
        visited.append(sub)
        items = look_round(sub, 6)
        if TV and not out_of_time():
            sweep(sub, 12)   # every item of the dialog / page it opened, too
        # Deeper: each option of what it opened (a dialog's choices, a page's options).
        if TV and depth < DEPTH:
            inner = screen_state()
            for it in items[:14]:
                if out_of_time() or DANGER.search(it or "") or LEAVE.match(it or ""):
                    continue
                if screen_state()[0] != inner[0] or not navigate_to(it, 20, ("UP", "DOWN", "LEFT", "RIGHT")):
                    continue
                res = press_and_return(sub, it, depth + 1)
                if not res or res == "closed":
                    break   # the choice closed what it was in: nothing left to press there
        # Close it (a page and its keyboard / a sheet over a dialog take more than one Back),
        # unless a choice in it already did.
        if not is_back(before):
            back_to(before)
        if screen_state()[0] != before[0]:
            note(screen, "BACK_DID_NOT_RETURN", f"Back from '{item}' did not come back to {before[0]} (now {screen_state()[0]})")
            ensure_app()
            return False
    elif depth > 0 and closed_itself(before, after):
        # A choice in a pop-up: picking it closes the pop-up, by design.
        return "closed"
    else:
        # A switch / choice in place: press again so nothing stays changed.
        cur = focus_label()
        if cur == item:
            key(OK, 1.2)
        elif cur is not None and cur != item:
            note(screen, "SELECTION_MOVED_AFTER_OK", f"OK on '{item}' moved the selection to '{cur}'")
    time.sleep(0.6)
    cur = focus_label()
    if cur is not None and cur != item:
        note(screen, "SELECTION_NOT_RESTORED", f"after '{item}' and Back, the selection was on '{cur}'")
    return True


def focus_hook(index=-1, label_start=None):
    """Select item number `index` (or the first whose label starts with the text) on the screen
    in front. Returns (how many items, the selected one's label, whether it worked)."""
    extras = ["--es", "label", label_start] if label_start else ["--ei", "index", str(index)]
    sh("run-as", PKG, "rm", "-f", "files/focus.txt")
    broadcast("com.techgorb.aurea.TEST_FOCUS", *extras)
    time.sleep(0.35)
    parts = sh("run-as", PKG, "cat", "files/focus.txt").rstrip("\n").split("\t")
    try:
        return int(parts[0]), parts[1], parts[2] == "true"
    except (ValueError, IndexError):
        return 0, "", False


def sweep(screen, limit=30):
    """From every item of the screen, each of the four directions. The app's checker judges
    each press (jumps across the screen, backwards, nowhere, skipped items…)."""
    home = top_activity()
    count, _, _ = focus_hook(-1)
    crawl_log.write(json.dumps({"sweep": screen, "items": count}) + "\n")
    if count == 0:
        note(screen, "NOTHING_SELECTABLE", "no item can be selected with the remote")
        return
    for i in range(min(count, limit)):
        if out_of_time():
            return
        for d in ("UP", "DOWN", "LEFT", "RIGHT"):
            _, name, ok = focus_hook(i)
            if not ok:
                break
            if DANGER.search(name or "") and d in ("LEFT", "RIGHT"):
                pass   # moving off it is harmless; only OK would act
            key(KEYS[d], 0.55)
        if top_activity() != home:
            note(screen, "LEFT_SCREEN_ON_ARROW", f"an arrow key from item {i} ('{name}') opened {top_activity()}")
            back_to((home, 1))
    audit(f"{screen} sweep")


MENU_TABS = re.compile(r"^(Home|Live|Movies|Series|Search|Settings)(, selected)?$")


def menu_reachable(screen):
    """From the screen's first item, Left (pressed a few times) must reach the side menu; so must Back."""
    for how in ("LEFT", "BACK"):
        _, start, _ = focus_hook(0)
        for _ in range(8):
            key(KEYS["LEFT"] if how == "LEFT" else BACK, 0.7)
            if MENU_TABS.match(focus_label() or ""):
                break
        if not MENU_TABS.match(focus_label() or ""):
            note(screen, "MENU_UNREACHABLE", f"pressing {how} from the top did not reach the side menu (from '{start}', ended on '{focus_label()}')")
        ensure_app()


def empty_states():
    """Screens with nothing to show: a search that finds nothing must not leave old details up."""
    for cls, args, field, name in (
        ("MobileAllLibraryActivity", "kind=MOVIE", "Search", "Movies"),
        ("MobileAllLibraryActivity", "kind=SERIES", "Search", "Series"),
        ("MobileLiveActivity", "", "Search", "Live TV"),
    ):
        if out_of_time():
            return
        open_screen(cls, args)
        if TV:
            key(KEYS["RIGHT"], 1.0)            # a title / channel selected first
        _, got, ok = focus_hook(label_start=field)
        if not ok:
            note(name, "SEARCH_NOT_FOUND", f"no '{field}' box to try a search with no results")
            continue
        sh("input", "text", "zzqxwv")
        time.sleep(4)
        shot(f"{name} search with no results")
        audit(f"{name} search with no results")
        visited.append(f"{name} › search with no results")
        for _ in range(6):
            key(67, 0.15)   # delete the text again
        key(BACK, 1.0)


def crawl_tv(screen, deep=True, limit=28):
    if out_of_time():
        note(screen, "SKIPPED", "out of time"); return
    visited.append(screen)
    items = look_round(screen)
    crawl_log.write(json.dumps({"screen": screen, "items": items}) + "\n")
    if not deep:
        return
    sweep(screen)
    pressed = 0
    for item in items:
        if out_of_time() or pressed >= limit:
            break
        if DANGER.search(item or "") or LEAVE.match(item or ""):
            continue
        if not navigate_to(item, 30, ("UP", "DOWN", "LEFT", "RIGHT")):
            crawl_log.write(json.dumps({"screen": screen, "not_reached": item, "on": focus_label()}) + "\n")
            continue
        state = screen_state()
        press_and_return(screen, item)
        pressed += 1
        if screen_state()[0] != state[0]:
            break


# ---------------------------------------------------------------- phone crawl

def clickables(root):
    """Tappable items, minus those whose centre sits under the bottom tab bar or the mini
    player: a tap there lands on the overlay (a tab), not on the item."""
    out = []
    if root is None:
        return out
    floor = None
    for n in root.iter("node"):
        if LEAVE.match(label(n) or "") and n.get("clickable") == "true":
            t = bounds(n)[1]
            if t > 1000 and (floor is None or t < floor):
                floor = t
        if (n.get("text") or "").strip().upper() == "NOW PLAYING":
            t = bounds(n)[1] - 40
            if t > 1000 and (floor is None or t < floor):
                floor = t
    for n in root.iter("node"):
        if n.get("clickable") != "true" or n.get("enabled") == "false":
            continue
        l, t, r, b = bounds(n)
        if r - l < 10 or b - t < 10:
            continue
        cy = (t + b) // 2
        if floor is not None and cy >= floor and not LEAVE.match(label(n) or ""):
            continue
        out.append((label(n), ((l + r) // 2, cy)))
    return out


def crawl_phone(screen, limit=30, scrolls=3):
    if out_of_time():
        note(screen, "SKIPPED", "out of time"); return
    visited.append(screen)
    look_round(screen)
    done = set()
    for page in range(scrolls + 1):
        root = dump()
        for text, (x, y) in clickables(root):
            if out_of_time() or len(done) >= limit:
                return
            if text in done or DANGER.search(text or "") or LEAVE.match(text or ""):
                continue
            done.add(text)
            before = screen_state()
            sh("input", "tap", str(x), str(y))
            time.sleep(1.8)
            crash_check(f"{screen} › {text}")
            if opened(before, screen_state()):
                sub = f"{screen} › {text}"
                visited.append(sub)
                shot(sub); audit(f"open {sub}")
                back_to(before)
                if screen_state()[0] != before[0]:
                    note(screen, "BACK_DID_NOT_RETURN", f"Back from '{text}' did not come back (now {screen_state()[0]})")
                    ensure_app()
                    return
            audit(f"after tapping {text}")
        sh("input", "swipe", "540", "1700", "540", "700", "400")
        time.sleep(1.2)
        shot(f"{screen} scrolled {page + 1}")
        audit(f"{screen} scrolled")


def crawl(screen, **kw):
    crawl_tv(screen, **kw) if TV else crawl_phone(screen, **{k: v for k, v in kw.items() if k == "limit"})


# ---------------------------------------------------------------- journeys

def seed_sources():
    import importlib.util
    spec = importlib.util.spec_from_file_location("fake_stalker", os.path.join(os.path.dirname(__file__), "..", "tv", "fake_stalker.py"))
    fake = importlib.util.module_from_spec(spec); spec.loader.exec_module(fake)
    fake.start(PORTAL_PORT, os.path.join(OUT, "portal_requests.log"))
    if PLAYLIST:
        broadcast("com.techgorb.aurea.TEST_ADD_SOURCE", "--es", "type", "M3U", "--es", "name", "Test playlist", "--es", "server", PLAYLIST)
    broadcast("com.techgorb.aurea.TEST_ADD_SOURCE", "--es", "type", "STALKER", "--es", "name", "Test portal",
              "--es", "server", f"http://10.0.2.2:{PORTAL_PORT}/stalker_portal/c/", "--es", "mac", "00:1A:79:12:34:56")
    # Imports run in the background: wait until both sources report in (at most ~2 min).
    for _ in range(24):
        time.sleep(5)
        if sh("run-as", PKG, "cat", "files/seed.txt").count("\n") >= (2 if PLAYLIST else 1):
            break
    time.sleep(45)
    seeded = sh("run-as", PKG, "cat", "files/seed.txt")
    crawl_log.write(json.dumps({"seed": seeded}) + "\n")


def title_pages():
    """A film's page, a series page and the player, reached the way a viewer would."""
    for kind, name in (("MOVIE", "Movies"), ("SERIES", "Series")):
        if out_of_time():
            return
        open_screen("MobileAllLibraryActivity", f"kind={kind}")
        time.sleep(3)
        if TV:
            # Every way out of the poster row and of the panel's search box and sort button.
            key(KEYS["RIGHT"], 1.0)
            for d in ("DOWN", "UP"):
                key(KEYS[d], 1.0); audit(f"{name} posters {d}")
                if focus_label() not in (None,) and top_activity() == "MobileAllLibraryActivity":
                    key(KEYS["DOWN"], 0.8)   # back out of the menu
                    key(KEYS["RIGHT"], 0.8)
            for start in ("Search", "Sort"):
                if navigate_to(start, 12, ("UP", "LEFT")) or any(focus_label() and focus_label().startswith(start) for _ in [0]):
                    key(KEYS["DOWN"], 1.0); key(KEYS["UP"], 1.0); key(KEYS["RIGHT"], 1.0); key(KEYS["LEFT"], 1.0)
            # Fresh screen, then Right from the categories to the posters; OK opens the title.
            open_screen("MobileAllLibraryActivity", f"kind={kind}")
            time.sleep(2)
            key(KEYS["RIGHT"], 1.5)
            key(OK, 3.5)
        else:
            root = dump()
            posters = [c for c in clickables(root) if c[1][1] > 600]
            if posters:
                sh("input", "tap", str(posters[0][1][0]), str(posters[0][1][1])); time.sleep(3.5)
        page = top_activity()
        if page in ("MobileVodDetailsActivity", "MobileSeriesActivity"):
            crawl(f"{name} title page ({page})", limit=12)
            if kind == "MOVIE" and not out_of_time():
                player_check()
        else:
            note(name, "TITLE_NOT_OPENED", f"could not open a title from {name} (on {page})")


def player_check():
    """Play, then open each control panel and move round in it."""
    if TV:
        if not navigate_to("Play", 8, ("UP", "DOWN", "LEFT", "RIGHT")):
            return
        key(OK, 8)
    else:
        if not tap_label("Play"):
            return
        time.sleep(8)
    if top_activity() not in ("MobilePlayerActivity", "VlcFallbackActivity"):
        note("Player", "PLAYER_NOT_OPENED", f"Play did not open the player ({top_activity()})")
        return
    visited.append("Player")
    shot("Player")
    if TV:
        key(OK, 1.2)   # controls up
        look_round("Player controls", 8)
        for name in ("Subtitles", "Audio track", "Picture size", "More options", "Settings"):
            if navigate_to(name, 10, ("RIGHT", "LEFT", "DOWN", "UP")):
                key(OK, 1.5)
                look_round(f"Player › {name}", 8)
                sweep(f"Player › {name}", 15)
                key(BACK, 1.2)
                if focus_label() != name:
                    note("Player", "SELECTION_NOT_RESTORED", f"after the {name} panel, selection on '{focus_label()}'")
    else:
        sh("input", "tap", "540", "900"); time.sleep(1)
        shot("Player controls"); audit("player controls")
    key(BACK, 2)
    key(BACK, 2)


def delete_source_check():
    """The one destructive check: add a throwaway source, delete it from Settings › Sources."""
    if out_of_time():
        return
    broadcast("com.techgorb.aurea.TEST_ADD_SOURCE", "--es", "type", "M3U", "--es", "name", "Delete me", "--es", "server", PLAYLIST or "http://10.0.2.2:1/x.m3u")
    time.sleep(8)
    open_screen("MobileSourceManagerActivity")
    target = None
    for attempt in range(6):
        root = dump()
        if root is not None:
            for n in root.iter("node"):
                if "Delete Delete me" in ((n.get("content-desc") or "") + "|" + (n.get("text") or "")):
                    target = n
        if target is not None:
            break
        if TV:
            for _ in range(4): key(KEYS["DOWN"], 0.4)
        else:
            sh("input", "swipe", "540", "1700", "540", "800", "400"); time.sleep(1)
    if target is None:
        note("Settings › Sources", "DELETE_NOT_FOUND", "no Delete button for the added source"); return
    if TV:
        navigate_to("Delete Delete me", 40, ("DOWN", "RIGHT", "UP", "LEFT"))
        key(OK, 1.5)
        shot("Delete source dialog")
        navigate_to("Delete", 6, ("RIGHT", "LEFT", "DOWN", "UP"))
        t0 = time.time()
        key(OK, 0.3)
    else:
        l, t, r, b = bounds(target)
        sh("input", "tap", str((l + r) // 2), str((t + b) // 2)); time.sleep(1.5)
        shot("Delete source dialog")
        t0 = time.time()
        tap_label("Delete")
    for _ in range(20):
        root = dump()
        if root is not None and not any(label(n) == "Delete me" for n in root.iter("node")):
            break
        time.sleep(0.5)
    # Each look at the screen takes about a second, so more than 4 s means the app was slow.
    took = time.time() - t0
    if took > 4:
        note("Settings › Sources", "SLOW_DELETE", f"the source took {took:.1f}s to leave the list")
    shot("Sources after delete")
    audit("after deleting a source")
    if TV:
        f = focus_label()
        if f is None:
            note("Settings › Sources", "NO_FOCUS", "nothing selected after deleting a source")


def main():
    sh("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    if TV:
        for ime in sh("ime", "list", "-s").split():
            sh("ime", "disable", ime)
    adb("logcat", "-c")
    sh("am", "start", "-W", "-n", f"{PKG}/com.techgorb.iptv.nativeapp.ui.MobileHomeActivity")
    time.sleep(6)
    dismiss_first_run()
    crawl("Home (no source)", deep=False) if TV else crawl("Home (no source)", limit=8)
    seed_sources()

    screens = [
        ("MobileHomeActivity", "", "Home"),
        ("MobileLiveActivity", "", "Live TV"),
        ("MobileAllLibraryActivity", "kind=MOVIE", "Movies"),
        ("MobileAllLibraryActivity", "kind=SERIES", "Series"),
        ("MobileSourceManagerActivity", "", "Settings"),
        ("MobileSettingsActivity", "category=playback", "Settings › Playback"),
        ("MobileSettingsActivity", "category=downloads", "Settings › Downloads & data"),
        ("MobileSettingsActivity", "category=subtitles", "Settings › Subtitles"),
        ("MobileSettingsActivity", "category=library", "Settings › Library"),
        ("MobileSettingsActivity", "category=privacy", "Settings › Security & privacy"),
        ("MobileSettingsActivity", "", "Settings › all pages"),
        ("DownloadsActivity", "", "Downloads"),
        ("HiddenContentActivity", "", "Hidden content"),
        ("MobileSecurityActivity", "", "Security"),
        ("MobileUsageActivity", "", "Data usage"),
        ("MobileBackupActivity", "", "Backup"),
        ("MobileSourceActivity", "", "Add source form"),
    ]
    if not TV:
        screens.append(("MobileGuideGridActivity", "", "TV guide grid"))
    only = os.environ.get("ONLY", "").strip().lower()
    if only == "probe":
        # What is behind the Settings panel when it is opened from the side menu, as a viewer would.
        for cls, args, name in (("MobileAllLibraryActivity", "kind=MOVIE", "Movies"), ("MobileLiveActivity", "", "Live")):
            open_screen(cls, args)
            time.sleep(4)
            shot(f"probe_{name}_before")
            for _ in range(4):
                key(KEYS["LEFT"], 0.8)
            navigate_to("Settings", 10, ("DOWN", "UP"))
            key(OK, 4)
            shot(f"probe_{name}_settings")
            open(os.path.join(OUT, f"probe_{name}.txt"), "w").write(
                sh("dumpsys", "activity", "activities") + "\n\n==== WINDOWS ====\n" + sh("dumpsys", "window", "windows"))
            back_to((cls, 1))
        finish()
        return
    if only:
        screens = [sc for sc in screens if sc[2].lower().startswith(only) or sc[0] in (
            "MobileBackupActivity", "MobileSecurityActivity", "MobileUsageActivity", "HiddenContentActivity") and only == "settings"]
    for cls, args, name in screens:
        if out_of_time():
            note(name, "SKIPPED", "out of time"); continue
        open_screen(cls, args)
        if top_activity() != cls:
            note(name, "NOT_OPENED", f"{cls} did not open (top: {top_activity()})")
            crash_check(name)
            continue
        crawl(name)
        crash_check(name)
        if TV and name in ("Home", "Live TV", "Movies", "Series", "Settings") and top_activity() == cls:
            menu_reachable(name)
    if not only or only in ("movies", "series"):
        title_pages()
    if not only:
        empty_states()
        delete_source_check()
    finish()


def finish():
    audit_raw = sh("run-as", PKG, "cat", "files/audit.jsonl")
    open(os.path.join(OUT, "audit.jsonl"), "w").write(audit_raw)
    rows = []
    for line in audit_raw.splitlines():
        try:
            rows.append(json.loads(line))
        except ValueError:
            pass
    by_kind = {}
    for r in rows:
        by_kind.setdefault(r.get("kind"), []).append(r)
    with open(os.path.join(OUT, "report.md"), "w") as f:
        f.write(f"# UI audit ({MODE})\n\nRan {int((time.time() - START) / 60)} min, {len(visited)} screens.\n\n")
        f.write(f"## Checker findings: {len(rows)}\n\n")
        for kind, items in sorted(by_kind.items(), key=lambda kv: -len(kv[1])):
            f.write(f"### {kind} ({len(items)})\n\n")
            for r in items[:200]:
                arrow = f" {r.get('dir')}" if r.get("dir") else ""
                f.write(f"- **{r.get('screen')}**{arrow}: '{r.get('from', '')}' → '{r.get('to', '')}' · {r.get('detail', '')}\n")
            f.write("\n")
        f.write(f"## Crawl findings: {len(notes)}\n\n")
        for s, k, d in notes:
            f.write(f"- **{s}** {k}: {d}\n")
        f.write("\n## Screens visited\n\n" + "\n".join(f"- {v}" for v in visited) + "\n")
    print(open(os.path.join(OUT, "report.md")).read()[:20000])


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        note("crawl", "CRAWL_ERROR", repr(e))
        finish()
        raise
    finally:
        crawl_log.close()
