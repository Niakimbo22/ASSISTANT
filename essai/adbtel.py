"""Petite boîte à outils : lire l'écran du téléphone simulé et le toucher."""
import re, subprocess, time, xml.etree.ElementTree as ET

P = "com.nico.talos"

def sh(cmd, binaire=False):
    r = subprocess.run(["adb", "shell", cmd] if not binaire else ["adb", "exec-out", cmd], capture_output=True, timeout=60)
    return r.stdout if binaire else r.stdout.decode("utf-8", "replace")

def photo(chemin):
    open(chemin, "wb").write(sh("screencap -p", True))

class Noeud:
    def __init__(self, e):
        self.e = e
        self.pkg = e.get("package", "")
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", e.get("bounds", "[0,0][0,0]")))
        self.b = (x1, y1, x2, y2)
        self.textes = [t for n in e.iter() for t in (n.get("text"), n.get("content-desc")) if t]
        self.nom = " | ".join(dict.fromkeys(self.textes))[:120]
        self.touchable = e.get("clickable") == "true" and e.get("enabled") == "true"
    def toucher(self):
        x1, y1, x2, y2 = self.b
        sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")

def ecran(essais=3):
    for _ in range(essais):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
        x = sh("cat /sdcard/u.xml")
        try:
            return [Noeud(e) for e in ET.fromstring(x).iter("node")]
        except ET.ParseError:
            time.sleep(1)
    return []

def devant():
    m = re.search(r"mCurrentFocus=.*? (\S+)/", sh("dumpsys window | grep mCurrentFocus"))
    return m.group(1).split("{")[-1] if m else ""

def plantages():
    r = subprocess.run(["adb", "logcat", "-d", "-b", "crash", "-v", "raw"], capture_output=True)
    return r.stdout.decode("utf-8", "replace")

def attendre(motif, delai=60, taper=False):
    fin = time.time() + delai
    while time.time() < fin:
        for n in ecran():
            if n.touchable and re.search(motif, n.nom, re.I):
                if taper: n.toucher()
                return n
        time.sleep(1)
    return None
