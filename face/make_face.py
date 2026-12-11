"""Builds face/src/main/res/raw/watchface.xml: BeyondStride's 🏁 50K training face (Watch Face Format v1).

Dec 11 2026 (owner: nutrition is off the watch, make a good-looking face with what matters for his 50K training).
Layout (450 x 450, round): minute ticks and a moving seconds dot around the edge; a top arc = race countdown and how far
through the training block (W6/25 + phase); big time; date + watch battery; readiness (left) and weather (right);
bottom row = this week's miles vs the plan, next long run, training load; today's workout on the last line.
Every complication stays customizable. Run: python3 face/make_face.py
"""
import math, os

LIME = "#FFC6F432"; ORANGE = "#FFF97316"; SKY = "#FF38BDF8"; GOLD = "#FFFBBF24"; VIOLET = "#FFA78BFA"; GREY = "#FF9CA3AF"
PKG = "io.github.michealsizemore1.beyondstride/io.github.michealsizemore1.beyondstride.run."
F = 'family="SYNC_TO_DEVICE"'
AMB_HIDE = '<Variant mode="AMBIENT" target="alpha" value="0"/>'

def text(x, y, w, h, tmpl, params, size, color, bold=True, amb=""):
    ps = "".join(f'<Parameter expression="{p}"/>' for p in params)
    return (f'<PartText x="{x}" y="{y}" width="{w}" height="{h}">{amb}<Text align="CENTER" ellipsis="TRUE">'
            f'<Font {F} size="{size}" color="{color}" weight="{"BOLD" if bold else "NORMAL"}"><Template>{tmpl}{ps}</Template></Font></Text></PartText>')

def dots(sz):
    """Status dot carried in the ring's minimum (see FaceData: -0.01 green, -0.02 orange, -0.03 red)."""
    d = 16 if sz >= 96 else 14; x = (sz - d) // 2; y = sz - d
    def cmp(name, col): return f'<Compare expression="{name}"><PartDraw x="0" y="0" width="{sz}" height="{sz}"><Ellipse x="{x}" y="{y}" width="{d}" height="{d}"><Fill color="{col}"/></Ellipse></PartDraw></Compare>'
    m = "[COMPLICATION.RANGED_VALUE_MIN]"
    return ('<Condition><Expressions>'
            f'<Expression name="green"><![CDATA[{m} < -0.005 && {m} > -0.015]]></Expression>'
            f'<Expression name="orange"><![CDATA[{m} < -0.015 && {m} > -0.025]]></Expression>'
            f'<Expression name="red"><![CDATA[{m} < -0.025 && {m} > -0.035]]></Expression></Expressions>'
            + cmp("green", "#FF22C55E") + cmp("orange", "#FFF59E0B") + cmp("red", "#FFEF4444") + '</Condition>')

def ring_slot(sid, x, y, sz, color, provider, default_sys, label_type="RANGED_VALUE"):
    c = sz / 2; r = sz - 8
    frac = "clamp((([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / ([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN])), 0, 1)"
    ty = int(sz * 0.19); ty2 = int(sz * 0.52)
    inner = (f'<Complication type="RANGED_VALUE"><PartDraw x="0" y="0" width="{sz}" height="{sz}">'
             f'<Ellipse x="6" y="6" width="{sz-12}" height="{sz-12}"><Fill color="#FF111827"/></Ellipse>'
             f'<Arc centerX="{c}" centerY="{c}" width="{r}" height="{r}" startAngle="-140" endAngle="140"><Stroke color="#33FFFFFF" thickness="7" cap="ROUND"/></Arc>'
             f'<Arc centerX="{c}" centerY="{c}" width="{r}" height="{r}" startAngle="-140" endAngle="140"><Stroke color="{color}" thickness="7" cap="ROUND"/>'
             f'<Transform target="endAngle" value="-140 + 280 * {frac}"/></Arc></PartDraw>'
             + text(2, ty, sz - 4, 32, "%s", ["[COMPLICATION.TEXT]"], 26, "#FFFFFFFF")
             + text(2, ty2, sz - 4, 32, "%s", ["[COMPLICATION.TITLE]"], 26, color) + dots(sz) + '</Complication>'
             f'<Complication type="SHORT_TEXT"><PartDraw x="0" y="0" width="{sz}" height="{sz}">'
             f'<Ellipse x="6" y="6" width="{sz-12}" height="{sz-12}"><Fill color="#FF111827"/></Ellipse>'
             f'<Ellipse x="4" y="4" width="{sz-8}" height="{sz-8}"><Stroke color="{color}" thickness="4"/></Ellipse></PartDraw>'
             + text(2, ty, sz - 4, 32, "%s", ["[COMPLICATION.TEXT]"], 26, "#FFFFFFFF")
             + text(2, ty2, sz - 4, 32, "%s", ["[COMPLICATION.TITLE]"], 26, color) + '</Complication>')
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
              + text(40, 80, w - 80, 34, "%s", ["[COMPLICATION.TITLE]"], 26, ORANGE) + '</Complication>')
    short = ('<Complication type="SHORT_TEXT">' + text(30, 38, w - 60, 40, "%s DAYS TO 50K", ["[COMPLICATION.TEXT]"], 30, "#FFFFFFFF")
             + text(40, 80, w - 80, 34, "%s", ["[COMPLICATION.TITLE]"], 26, ORANGE) + '</Complication>')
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

def build():
    parts = ['<?xml version="1.0" encoding="utf-8"?>',
             '<!-- BeyondStride 🏁 50K training face (Watch Face Format v1), generated by face/make_face.py — edit that, not this. -->',
             '<WatchFace width="450" height="450" clipShape="CIRCLE">',
             '<Metadata key="CLOCK_TYPE" value="DIGITAL"/><Metadata key="PREVIEW_TIME" value="10:08:32"/>',
             '<Scene backgroundColor="#FF000000">', ticks(), race_slot(),
             # Time, then date + watch battery.
             '<DigitalClock x="95" y="142" width="260" height="100"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="0" y="0" width="260" height="100">'
             f'<Font {F} size="92" color="#FFFFFFFF" weight="BOLD"></Font></TimeText></DigitalClock>',
             text(105, 240, 240, 34, "%s %s  ·  %s%%", ["[DAY_OF_WEEK_S]", "[DAY]", "[BATTERY_PERCENT]"], 26, GREY, amb=""),
             ring_slot(8, 12, 150, 90, LIME, "ReadinessComplication", "WATCH_BATTERY"),
             ring_slot(3, 348, 150, 90, SKY, "WeatherComplication", "DAY_OF_WEEK", "SHORT_TEXT"),
             ring_slot(4, 72, 284, 96, GOLD, "WeekMilesComplication", "STEP_COUNT"),
             ring_slot(5, 177, 294, 96, ORANGE, "LongRunComplication", "DATE"),
             ring_slot(6, 282, 284, 96, VIOLET, "LoadComplication", "WATCH_BATTERY"),
             # Today's workout.
             f'<ComplicationSlot slotId="7" x="112" y="394" width="226" height="34" supportedTypes="LONG_TEXT SHORT_TEXT" isCustomizable="TRUE">'
             f'<DefaultProviderPolicy defaultSystemProvider="NEXT_EVENT" defaultSystemProviderType="LONG_TEXT" primaryProvider="{PKG}WorkoutComplication" primaryProviderType="LONG_TEXT"/>'
             '<BoundingBox x="0" y="0" width="226" height="34"/>'
             '<Complication type="LONG_TEXT">' + text(0, 0, 226, 34, "%s", ["[COMPLICATION.TEXT]"], 26, LIME) + '</Complication>'
             '<Complication type="SHORT_TEXT">' + text(0, 0, 226, 34, "%s %s", ["[COMPLICATION.TITLE]", "[COMPLICATION.TEXT]"], 26, LIME) + '</Complication>'
             '</ComplicationSlot>',
             '</Scene></WatchFace>']
    return "\n".join(parts) + "\n"

if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    open(os.path.join(here, "src/main/res/raw/watchface.xml"), "w", encoding="utf-8").write(build())
    print("wrote watchface.xml")
