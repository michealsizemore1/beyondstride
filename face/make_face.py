"""Builds face/src/main/res/raw/watchface.xml: BeyondStride's 🏁 50K training face (Watch Face Format v1).

Dec 11 2026 (owner: nutrition is off the watch, make a good-looking face with what matters for his 50K training).
Layout (450 x 450, round): minute ticks and a moving seconds dot around the edge; a top arc = race countdown and how far
through the training block (W6/25 + phase); big time; date + watch battery; readiness (left) and weather (right);
bottom row = this week's miles vs the plan, next long run, training load; today's workout on the last line.
Every complication stays customizable. Run: python3 face/make_face.py
"""
import math, os

LIME = "#FFC6F432"; ORANGE = "#FF2DD4BF"; SILVER = "#FFE5E7EB";  # ORANGE is teal since Dec 11 2026 (owner: red/orange is hard on his eyes)
_x = 0; SKY = "#FF38BDF8"; GOLD = "#FFFBBF24"; VIOLET = "#FFA78BFA"; GREY = "#FF9CA3AF"
PKG = "io.github.michealsizemore1.beyondstride/io.github.michealsizemore1.beyondstride.run."
F = 'family="SYNC_TO_DEVICE"'
AMB_HIDE = '<Variant mode="AMBIENT" target="alpha" value="0"/>'

def text(x, y, w, h, tmpl, params, size, color, bold=True, amb=""):
    ps = "".join(f'<Parameter expression="{p}"/>' for p in params)
    return (f'<PartText x="{x}" y="{y}" width="{w}" height="{h}">{amb}<Text align="CENTER" ellipsis="TRUE">'
            f'<Font {F} size="{size}" color="{color}" weight="{"BOLD" if bold else "NORMAL"}"><Template>{tmpl}{ps}</Template></Font></Text></PartText>')

# Status dots: green good, yellow caution, white warning (no red: owner, Dec 11 2026).
def dots(sz):
    """Status dot carried in the ring's minimum (see FaceData: -0.01 green, -0.02 orange, -0.03 red)."""
    d = 16 if sz >= 96 else 14; x = (sz - d) // 2; y = sz - d
    def cmp(name, col): return f'<Compare expression="{name}"><PartDraw x="0" y="0" width="{sz}" height="{sz}"><Ellipse x="{x}" y="{y}" width="{d}" height="{d}"><Fill color="{col}"/></Ellipse></PartDraw></Compare>'
    m = "[COMPLICATION.RANGED_VALUE_MIN]"
    return ('<Condition><Expressions>'
            f'<Expression name="green"><![CDATA[{m} < -0.005 && {m} > -0.015]]></Expression>'
            f'<Expression name="orange"><![CDATA[{m} < -0.015 && {m} > -0.025]]></Expression>'
            f'<Expression name="red"><![CDATA[{m} < -0.025 && {m} > -0.035]]></Expression></Expressions>'
            + cmp("green", "#FF22C55E") + cmp("orange", "#FFFACC15") + cmp("red", "#FFFFFFFF") + '</Condition>')

def ring_slot(sid, x, y, sz, color, provider, default_sys, label_type="RANGED_VALUE", ts=26):
    c = sz / 2; r = sz - 8
    frac = "clamp((([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / ([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN])), 0, 1)"
    # Dec 11 2026 (owner: tiles a bit small): 104-px rings with a 30-px value.
    big = sz >= 100; vs = 30 if big else 26; ty = int(sz * (0.17 if big else 0.19)); ty2 = int(sz * 0.53)
    inner = (f'<Complication type="RANGED_VALUE"><PartDraw x="0" y="0" width="{sz}" height="{sz}">'
             f'<Ellipse x="6" y="6" width="{sz-12}" height="{sz-12}"><Fill color="#FF111827"/></Ellipse>'
             f'<Arc centerX="{c}" centerY="{c}" width="{r}" height="{r}" startAngle="-140" endAngle="140"><Stroke color="#33FFFFFF" thickness="7" cap="ROUND"/></Arc>'
             f'<Arc centerX="{c}" centerY="{c}" width="{r}" height="{r}" startAngle="-140" endAngle="140"><Stroke color="{color}" thickness="7" cap="ROUND"/>'
             f'<Transform target="endAngle" value="-140 + 280 * {frac}"/></Arc></PartDraw>'
             + text(2, ty, sz - 4, 38, "%s", ["[COMPLICATION.TEXT]"], vs, "#FFFFFFFF")
             + text(2, ty2, sz - 4, 32, "%s", ["[COMPLICATION.TITLE]"], ts, color) + dots(sz) + '</Complication>'
             f'<Complication type="SHORT_TEXT"><PartDraw x="0" y="0" width="{sz}" height="{sz}">'
             f'<Ellipse x="6" y="6" width="{sz-12}" height="{sz-12}"><Fill color="#FF111827"/></Ellipse>'
             f'<Ellipse x="4" y="4" width="{sz-8}" height="{sz-8}"><Stroke color="{color}" thickness="4"/></Ellipse></PartDraw>'
             + text(2, ty, sz - 4, 38, "%s", ["[COMPLICATION.TEXT]"], vs, "#FFFFFFFF")
             + text(2, ty2, sz - 4, 32, "%s", ["[COMPLICATION.TITLE]"], ts, color) + '</Complication>')
    return (f'<ComplicationSlot slotId="{sid}" x="{x}" y="{y}" width="{sz}" height="{sz}" supportedTypes="RANGED_VALUE SHORT_TEXT" isCustomizable="TRUE">'
            f'<DefaultProviderPolicy defaultSystemProvider="{default_sys}" defaultSystemProviderType="SHORT_TEXT" primaryProvider="{PKG}{provider}" primaryProviderType="{label_type}"/>'
            f'<BoundingOval x="0" y="0" width="{sz}" height="{sz}"/>{inner}</ComplicationSlot>')

def race_slot():
    # Top arc: a 400-px circle centred on the face; the slot's box starts at (45, 12) so the face centre is (180, 213) inside it.
    x0, y0, w, h = 45, 12, 360, 128; cx, cy, d = 225 - x0, 225 - y0, 404
    frac = "clamp((([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / ([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN])), 0, 1)"
    arcs = (f'<Arc centerX="{cx}" centerY="{cy}" width="{d}" height="{d}" startAngle="-52" endAngle="52"><Stroke color="#33FFFFFF" thickness="10" cap="ROUND"/></Arc>'
            f'<Arc centerX="{cx}" centerY="{cy}" width="{d}" height="{d}" startAngle="-52" endAngle="52"><Stroke color="{ORANGE}" thickness="10" cap="ROUND"/>'
            f'<Transform target="endAngle" value="-52 + 104 * {frac}"/></Arc>')
    flag = ""
    ranged = (f'<Complication type="RANGED_VALUE"><PartDraw x="0" y="0" width="{w}" height="{h}">{arcs}</PartDraw>{flag}'
              + text(30, 38, w - 60, 40, "%s DAYS TO 50K", ["[COMPLICATION.TEXT]"], 30, "#FFFFFFFF")
              + text(20, 80, w - 40, 34, "%s", ["[COMPLICATION.TITLE]"], 26, ORANGE) + '</Complication>')
    short = ('<Complication type="SHORT_TEXT">' + text(30, 38, w - 60, 40, "%s DAYS TO 50K", ["[COMPLICATION.TEXT]"], 30, "#FFFFFFFF")
             + text(20, 80, w - 40, 34, "%s", ["[COMPLICATION.TITLE]"], 26, ORANGE) + '</Complication>')
    long_ = ('<Complication type="LONG_TEXT">' + text(30, 50, w - 60, 40, "%s", ["[COMPLICATION.TEXT]"], 26, "#FFFFFFFF") + '</Complication>')
    return (f'<ComplicationSlot slotId="1" x="{x0}" y="{y0}" width="{w}" height="{h}" supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT" isCustomizable="TRUE">'
            f'<DefaultProviderPolicy defaultSystemProvider="DATE" defaultSystemProviderType="SHORT_TEXT" primaryProvider="{PKG}RaceComplication" primaryProviderType="RANGED_VALUE"/>'
            f'<BoundingBox x="0" y="0" width="{w}" height="{h}"/>{ranged}{short}{long_}</ComplicationSlot>')

def ticks():
    out = ['<PartDraw x="0" y="0" width="450" height="450">' + AMB_HIDE]
    for i in range(60):
        a = math.radians(i * 6); big = i % 5 == 0
        r1, r2 = (206, 222) if big else (214, 222)
        x1, y1 = 225 + r1 * math.sin(a), 225 - r1 * math.cos(a); x2, y2 = 225 + r2 * math.sin(a), 225 - r2 * math.cos(a)
        out.append(f'<Line startX="{x1:.1f}" startY="{y1:.1f}" endX="{x2:.1f}" endY="{y2:.1f}"><Stroke color="{"#88FFFFFF" if big else "#33FFFFFF"}" thickness="{3 if big else 2}" cap="ROUND"/></Line>')
    out.append('</PartDraw>')
    # Seconds: a lime dot travelling round the edge.
    out.append(f'<PartDraw x="0" y="0" width="450" height="450" angle="0" pivotX="0.5" pivotY="0.5">{AMB_HIDE}'
               f'<Transform target="angle" value="[SECOND] * 6"/><Ellipse x="219" y="3" width="12" height="12"><Fill color="{LIME}"/></Ellipse></PartDraw>')
    return "".join(out)


# ── 🌄 Background (Dec 11 2026, owner: "a weather background with how the day should look") ──
# Sky colours follow the watch's clock (dawn, day, dusk, night); on top, today's weather from SkyComplication
# (0 clear, 1 partly cloudy, 2 overcast, 3 fog, 4 rain, 5 snow, 6 storms); then a dark mountain ridge. Kept dark and soft
# so the numbers stay easy to read; all of it disappears in ambient mode.
import random

def full(inner, extra=""):
    return f'<PartDraw x="0" y="0" width="450" height="450"{extra}>{AMB_HIDE}{inner}</PartDraw>'

def sky_rect(colors, positions):
    return full(f'<Rectangle x="0" y="0" width="450" height="450"><Fill color="#FF000000"><LinearGradient startX="225" startY="0" endX="225" endY="450" colors="{colors}" positions="{positions}"/></Fill></Rectangle>')

def sky():
    c = lambda n, e: f'<Expression name="{n}"><![CDATA[{e}]]></Expression>'
    return ('<Condition><Expressions>' + c("night", "[HOUR_0_23] < 6 || [HOUR_0_23] >= 20") + c("dawn", "[HOUR_0_23] >= 6 && [HOUR_0_23] < 8")
            + c("dusk", "[HOUR_0_23] >= 17 && [HOUR_0_23] < 20") + '</Expressions>'
            + '<Compare expression="night">' + sky_rect("#FF0A1030 #FF060A1C #FF000000", "0 0.55 1") + '</Compare>'
            + '<Compare expression="dawn">' + sky_rect("#FF2A1D52 #FF6B3550 #FF8A4B32 #FF140E16", "0 0.35 0.62 1") + '</Compare>'
            + '<Compare expression="dusk">' + sky_rect("#FF22184A #FF7A3448 #FFA2502A #FF120C12", "0 0.38 0.64 1") + '</Compare>'
            + '<Default>' + sky_rect("#FF1B4B86 #FF2D6299 #FF1A3E62 #FF0A1828", "0 0.35 0.7 1") + '</Default></Condition>')

def cloud(cx, cy, k, col):
    e = lambda x, y, w, h: f'<Ellipse x="{cx + x*k:.0f}" y="{cy + y*k:.0f}" width="{w*k:.0f}" height="{h*k:.0f}"><Fill color="{col}"/></Ellipse>'
    return e(-60, -10, 70, 46) + e(-28, -34, 70, 66) + e(14, -20, 62, 52) + f'<RoundRectangle x="{cx-62*k:.0f}" y="{cy+4*k:.0f}" width="{136*k:.0f}" height="{30*k:.0f}" cornerRadiusX="{15*k:.0f}" cornerRadiusY="{15*k:.0f}"><Fill color="{col}"/></RoundRectangle>'

SUN = (368, 122)
def sun():
    x, y = SUN
    return (f'<Ellipse x="{x-90}" y="{y-90}" width="180" height="180"><Fill color="#00000000"><RadialGradient centerX="{x}" centerY="{y}" radius="90" colors="#66FBBF24 #22F59E0B #00F59E0B" positions="0 0.45 1"/></Fill></Ellipse>'
            f'<Ellipse x="{x-24}" y="{y-24}" width="48" height="48"><Fill color="#FFFDE68A"/></Ellipse>')
def moon():
    x, y = SUN
    return (f'<Ellipse x="{x-60}" y="{y-60}" width="120" height="120"><Fill color="#00000000"><RadialGradient centerX="{x}" centerY="{y}" radius="60" colors="#33E5E7EB #00E5E7EB" positions="0 1"/></Fill></Ellipse>'
            f'<Ellipse x="{x-20}" y="{y-20}" width="40" height="40"><Fill color="#FFE5E7EB"/></Ellipse><Ellipse x="{x-10}" y="{y-26}" width="40" height="40"><Fill color="#FF0A1030"/></Ellipse>')
def stars():
    r = random.Random(7); out = []
    for _ in range(34):
        x, y = r.uniform(40, 410), r.uniform(30, 300); d = r.choice([2, 2, 3, 3, 4]); a = r.choice(["99", "BB", "DD", "77"])
        if (x - 225) ** 2 + (y - 225) ** 2 > 205 ** 2: continue
        out.append(f'<Ellipse x="{x:.0f}" y="{y:.0f}" width="{d}" height="{d}"><Fill color="#{a}FFFFFF"/></Ellipse>')
    return "".join(out)
def rain(col="#55BFDBFE", n=46, seed=3):
    r = random.Random(seed); out = []
    for _ in range(n):
        x, y = r.uniform(30, 420), r.uniform(150, 400); l = r.uniform(14, 24)
        out.append(f'<Line startX="{x:.0f}" startY="{y:.0f}" endX="{x-5:.0f}" endY="{y+l:.0f}"><Stroke color="{col}" thickness="2" cap="ROUND"/></Line>')
    return "".join(out)
def snow():
    r = random.Random(5); out = []
    for _ in range(50):
        x, y = r.uniform(30, 420), r.uniform(140, 410); d = r.choice([4, 5, 6, 7])
        out.append(f'<Ellipse x="{x:.0f}" y="{y:.0f}" width="{d}" height="{d}"><Fill color="#AAFFFFFF"/></Ellipse>')
    return "".join(out)
def fog():
    return "".join(f'<RoundRectangle x="{x}" y="{y}" width="{w}" height="18" cornerRadiusX="9" cornerRadiusY="9"><Fill color="#22FFFFFF"/></RoundRectangle>'
                   for x, y, w in [(30, 150, 300), (120, 196, 300), (20, 244, 340), (100, 292, 320), (40, 340, 300)])
def bolt():
    pts = [(412, 246), (393, 280), (409, 280), (388, 320)]
    return "".join(f'<Line startX="{a[0]}" startY="{a[1]}" endX="{b[0]}" endY="{b[1]}"><Stroke color="#DDFDE047" thickness="6" cap="ROUND"/></Line>' for a, b in zip(pts, pts[1:]))
def dim(a):
    return f'<Rectangle x="0" y="0" width="450" height="450"><Fill color="#{a}0B1220"/></Rectangle>'

def weather_slot():
    v = "[COMPLICATION.RANGED_VALUE_VALUE]"; nightE = "([HOUR_0_23] < 6 || [HOUR_0_23] >= 20)"; dayE = "([HOUR_0_23] >= 6 && [HOUR_0_23] < 20)"
    ex = lambda n, e: f'<Expression name="{n}"><![CDATA[{e}]]></Expression>'
    W = lambda col: "#{}FFFFFF".format(col)
    looks = [
        ("clearDay", f"{v} < 0.5 && {dayE}", sun()),
        ("clearNight", f"{v} < 0.5 && {nightE}", stars() + moon()),
        ("partlyDay", f"{v} >= 0.5 && {v} < 1.5 && {dayE}", sun() + cloud(318, 150, 0.8, "#55FFFFFF") + cloud(96, 112, 0.65, "#2EFFFFFF")),
        ("partlyNight", f"{v} >= 0.5 && {v} < 1.5 && {nightE}", stars() + moon() + cloud(318, 150, 0.8, "#33FFFFFF") + cloud(96, 112, 0.65, "#28FFFFFF")),
        ("overcast", f"{v} >= 1.5 && {v} < 2.5", dim("55") + cloud(90, 110, 0.9, "#30CBD5E1") + cloud(250, 92, 1.0, "#38CBD5E1") + cloud(360, 150, 0.8, "#30CBD5E1") + cloud(170, 168, 0.7, "#28CBD5E1")),
        ("fog", f"{v} >= 2.5 && {v} < 3.5", dim("44") + fog()),
        ("rain", f"{v} >= 3.5 && {v} < 4.5", dim("66") + cloud(90, 108, 0.9, "#38AAB4C3") + cloud(250, 90, 1.0, "#40AAB4C3") + cloud(360, 146, 0.8, "#38AAB4C3") + rain()),
        ("snow", f"{v} >= 4.5 && {v} < 5.5", dim("44") + cloud(110, 108, 0.9, "#3CE2E8F0") + cloud(300, 100, 1.0, "#44E2E8F0") + snow()),
        ("storm", f"{v} >= 5.5", dim("88") + cloud(90, 108, 0.95, "#50707B8C") + cloud(250, 88, 1.05, "#58707B8C") + cloud(360, 146, 0.85, "#50707B8C") + bolt() + rain("#66BFDBFE", 56, 9)),
    ]
    cond = ('<Condition><Expressions>' + "".join(ex(n, e) for n, e, _ in looks) + '</Expressions>'
            + "".join(f'<Compare expression="{n}">{full(d)}</Compare>' for n, _, d in looks) + '</Condition>')
    # The slot covers the whole face for drawing, but its tap area is a 1-px corner outside the circle, so it never steals taps.
    return ('<ComplicationSlot slotId="9" x="0" y="0" width="450" height="450" supportedTypes="RANGED_VALUE" isCustomizable="FALSE">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE" primaryProvider="{PKG}SkyComplication" primaryProviderType="RANGED_VALUE"/>'
            f'<BoundingBox x="0" y="0" width="1" height="1"/><Complication type="RANGED_VALUE">{cond}</Complication></ComplicationSlot>')

def ridge():
    peak = lambda cx, cy, sz, top, bot: (f'<PartDraw x="{cx-sz//2}" y="{cy-sz//2}" width="{sz}" height="{sz}" angle="45" pivotX="0.5" pivotY="0.5">{AMB_HIDE}'
                                       f'<Rectangle x="0" y="0" width="{sz}" height="{sz}"><Fill color="{bot}"><LinearGradient startX="0" startY="0" endX="{sz}" endY="{sz}" colors="{top} {bot}" positions="0 0.6"/></Fill></Rectangle></PartDraw>')
    return (peak(330, 486, 290, "#FF1E3A34", "#FF0A1612") + peak(118, 478, 250, "#FF1A332D", "#FF08120F") + peak(232, 470, 170, "#FF223F37", "#FF0B1814")
            # a soft dark centre so the time and numbers stay readable on any sky
            + full('<Ellipse x="25" y="25" width="400" height="400"><Fill color="#00000000"><RadialGradient centerX="225" centerY="215" radius="200" colors="#77000000 #33000000 #00000000" positions="0 0.6 1"/></Fill></Ellipse>'))

def build():
    parts = ['<?xml version="1.0" encoding="utf-8"?>',
             '<!-- BeyondStride 🏁 50K training face (Watch Face Format v1), generated by face/make_face.py — edit that, not this. -->',
             '<WatchFace width="450" height="450" clipShape="CIRCLE">',
             '<Metadata key="CLOCK_TYPE" value="DIGITAL"/><Metadata key="PREVIEW_TIME" value="10:08:32"/>',
             '<Scene backgroundColor="#FF000000">', sky(), weather_slot(), ridge(), ticks(), race_slot(),
             # Time, then date + watch battery.
             '<DigitalClock x="95" y="142" width="260" height="100"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="0" y="0" width="260" height="100">'
             f'<Font {F} size="92" color="#FFFFFFFF" weight="BOLD"></Font></TimeText></DigitalClock>',
             text(105, 240, 240, 34, "%s %s  ·  %s%%", ["[DAY_OF_WEEK_S]", "[DAY]", "[BATTERY_PERCENT]"], 26, GREY, amb=""),
             ring_slot(8, 6, 146, 104, LIME, "ReadinessComplication", "WATCH_BATTERY"),
             ring_slot(3, 340, 146, 104, SKY, "WeatherComplication", "DAY_OF_WEEK", "SHORT_TEXT", ts=23),
             ring_slot(4, 65, 276, 104, GOLD, "WeekMilesComplication", "STEP_COUNT"),
             ring_slot(5, 173, 290, 104, SILVER, "LongRunComplication", "DATE"),
             ring_slot(6, 281, 276, 104, VIOLET, "LoadComplication", "WATCH_BATTERY"),
             # Today's workout.
             f'<ComplicationSlot slotId="7" x="125" y="398" width="200" height="34" supportedTypes="LONG_TEXT SHORT_TEXT" isCustomizable="TRUE">'
             f'<DefaultProviderPolicy defaultSystemProvider="NEXT_EVENT" defaultSystemProviderType="LONG_TEXT" primaryProvider="{PKG}WorkoutComplication" primaryProviderType="LONG_TEXT"/>'
             '<BoundingBox x="0" y="0" width="200" height="34"/>'
             '<Complication type="LONG_TEXT">' + text(0, 0, 200, 34, "%s", ["[COMPLICATION.TEXT]"], 26, LIME) + '</Complication>'
             '<Complication type="SHORT_TEXT">' + text(0, 0, 200, 34, "%s %s", ["[COMPLICATION.TITLE]", "[COMPLICATION.TEXT]"], 26, LIME) + '</Complication>'
             '</ComplicationSlot>',
             '</Scene></WatchFace>']
    return "\n".join(parts) + "\n"

if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    open(os.path.join(here, "src/main/res/raw/watchface.xml"), "w", encoding="utf-8").write(build())
    print("wrote watchface.xml")
