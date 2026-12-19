#!/usr/bin/env python3
"""
Writes the three brief widget layouts (2x2, 4x2, 4x4) from one template.

The "Mission control" widget (v0.26.0): a fixed night panel, the orbit ring
drawn as a bitmap by WidgetOrbit, and a row block that is IDENTICAL at every
size so BriefWidgetProvider binds any of them with one piece of code.
check_widget_wiring.py compares the row counts here with BriefRender.

Colours are fixed mc_* values with no night variant: the panel is dark in
light and dark mode alike, which is what lets the provider tint rows with
resolved colour ints without baking in the wrong theme.

Run: python3 tools/gen_widget_layouts.py   (then commit the three XMLs)
"""
import pathlib

OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/layout"
A = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def row(n, title_sp, gap):
    return f'''
        <LinearLayout android:id="@+id/widgetRow{n}"
            android:layout_width="match_parent" android:layout_height="wrap_content"
            android:orientation="horizontal" android:gravity="center_vertical"
            android:baselineAligned="false" android:paddingTop="{gap}dp" android:paddingBottom="{gap}dp">
            <FrameLayout android:layout_width="24dp" android:layout_height="24dp"
                android:layout_marginEnd="10dp">
                <ImageView android:id="@+id/widgetTile{n}"
                    android:layout_width="match_parent" android:layout_height="match_parent"
                    android:scaleType="fitXY" android:contentDescription="@null"
                    android:src="@drawable/mc_tile" />
                <ImageView android:id="@+id/widgetIcon{n}"
                    android:layout_width="13dp" android:layout_height="13dp"
                    android:layout_gravity="center" android:contentDescription="@null"
                    android:src="@drawable/ic_kind_note" />
            </FrameLayout>
            <LinearLayout android:layout_width="0dp" android:layout_weight="1"
                android:layout_height="wrap_content" android:orientation="vertical">
                <TextView android:id="@+id/widgetTitle{n}"
                    android:layout_width="match_parent" android:layout_height="wrap_content"
                    android:fontFamily="sans-serif-medium" android:textSize="{title_sp}sp"
                    android:textColor="@color/mc_text" android:includeFontPadding="false"
                    android:maxLines="1" android:ellipsize="end" android:text="" />
                <TextView android:id="@+id/widgetText{n}"
                    android:layout_width="match_parent" android:layout_height="wrap_content"
                    android:paddingTop="2dp" android:textSize="11.5sp"
                    android:textColor="@color/mc_haze" android:includeFontPadding="false"
                    android:maxLines="1" android:ellipsize="end" android:text="" />
            </LinearLayout>
            <FrameLayout android:layout_width="wrap_content" android:layout_height="wrap_content"
                android:layout_marginStart="8dp">
                <ImageView android:id="@+id/widgetPill{n}"
                    android:layout_width="match_parent" android:layout_height="match_parent"
                    android:scaleType="fitXY" android:contentDescription="@null"
                    android:src="@drawable/mc_chip" />
                <TextView android:id="@+id/widgetMark{n}"
                    android:layout_width="wrap_content" android:layout_height="wrap_content"
                    android:paddingStart="8dp" android:paddingEnd="8dp"
                    android:paddingTop="3dp" android:paddingBottom="3dp"
                    android:fontFamily="sans-serif-medium" android:textSize="10.5sp"
                    android:textColor="@color/mc_violet_soft" android:maxLines="1" android:text="" />
            </FrameLayout>
        </LinearLayout>'''


def orbit(dp):
    return f'''<ImageView android:id="@+id/widgetOrbit"
            android:layout_width="{dp}dp" android:layout_height="{dp}dp"
            android:scaleType="fitCenter" android:contentDescription="@string/orbit_desc_short"
            android:src="@drawable/mc_orbit_preview" />'''


def head(brand_sp, clock):
    c = ('''
            <TextClock android:layout_width="wrap_content" android:layout_height="wrap_content"
                android:paddingTop="3dp" android:format12Hour="EEE, d MMM" android:format24Hour="EEE, d MMM"
                android:textSize="11sp" android:textColor="@color/mc_haze"
                android:includeFontPadding="false" android:maxLines="1" />''' if clock else "")
    return f'''<LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content"
            android:orientation="horizontal" android:gravity="center_vertical">
            <LinearLayout android:layout_width="0dp" android:layout_weight="1"
                android:layout_height="wrap_content" android:orientation="vertical">
                <TextView android:layout_width="wrap_content" android:layout_height="wrap_content"
                    android:text="@string/widget_header_brand" android:fontFamily="sans-serif-medium"
                    android:textColor="@color/mc_violet_soft" android:textSize="{brand_sp}sp"
                    android:includeFontPadding="false" android:maxLines="1" />{c}
            </LinearLayout>
            <TextView android:id="@+id/widgetOverdue"
                android:layout_width="wrap_content" android:layout_height="wrap_content"
                android:paddingStart="8dp" android:paddingEnd="8dp"
                android:paddingTop="2dp" android:paddingBottom="2dp"
                android:background="@drawable/mc_overdue_chip"
                android:fontFamily="sans-serif-medium" android:textSize="10.5sp"
                android:textColor="@color/mc_saffron" android:maxLines="1" android:text="" />
        </LinearLayout>'''


EMPTY = '''<TextView android:id="@+id/widgetEmpty" android:layout_width="match_parent"
            android:layout_height="wrap_content" android:paddingTop="8dp"
            android:text="@string/widget_empty" android:textColor="@color/mc_haze"
            android:textSize="12sp" android:lineSpacingExtra="2dp" />'''

FOLD = '''<TextView android:id="@+id/widgetFold" android:layout_width="match_parent"
        android:layout_height="wrap_content" android:paddingTop="6dp"
        android:textSize="10.5sp" android:textColor="@color/mc_dim"
        android:maxLines="1" android:ellipsize="end" android:text="" />'''


def rows(n, sp, gap):
    # height 0 + weight 1: the rows absorb any squeeze, never the fold line
    # (v0.13.0 shipped the fold sliced in half on a real 4x2).
    return ('''<LinearLayout android:layout_width="match_parent" android:layout_height="0dp"
        android:layout_weight="1" android:orientation="vertical">'''
            + "".join(row(i, sp, gap) for i in range(1, n + 1)) + "\n    </LinearLayout>")


def root(body, pad):
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- GENERATED by tools/gen_widget_layouts.py; edit the generator, not this file. -->
<LinearLayout {A}
    android:id="@+id/widgetRoot"
    android:layout_width="match_parent" android:layout_height="match_parent"
    android:orientation="vertical" android:background="@drawable/mc_panel"
    android:padding="{pad}dp">
{body}
</LinearLayout>
'''


def w4x2():
    return root(f'''    <LinearLayout android:layout_width="match_parent" android:layout_height="0dp"
        android:layout_weight="1" android:orientation="horizontal">
        {orbit(86)}
        <LinearLayout android:layout_width="0dp" android:layout_weight="1"
            android:layout_height="match_parent" android:orientation="vertical"
            android:paddingStart="12dp">
        {head(13, False)}
        {EMPTY}
        {rows(3, 13, 3)}
        {FOLD}
        </LinearLayout>
    </LinearLayout>''', 13)


def w2x2():
    return root(f'''    <LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content"
        android:orientation="horizontal" android:gravity="center_vertical">
        {orbit(62)}
        <LinearLayout android:layout_width="0dp" android:layout_weight="1"
            android:layout_height="wrap_content" android:orientation="vertical"
            android:paddingStart="10dp">
        {head(12, True)}
        </LinearLayout>
    </LinearLayout>
    {EMPTY}
    {rows(1, 13.5, 6)}''', 12)


def w4x4():
    return root(f'''    <LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content"
        android:orientation="horizontal" android:gravity="center_vertical"
        android:paddingBottom="6dp">
        {orbit(104)}
        <LinearLayout android:layout_width="0dp" android:layout_weight="1"
            android:layout_height="wrap_content" android:orientation="vertical"
            android:paddingStart="14dp">
        {head(15, True)}
        </LinearLayout>
    </LinearLayout>
    {EMPTY}
    {rows(7, 13.5, 4)}
    {FOLD}''', 14)


if __name__ == "__main__":
    for name, xml in (("2x2", w2x2()), ("4x2", w4x2()), ("4x4", w4x4())):
        (OUT / f"widget_brief_{name}.xml").write_text(xml)
        print("wrote", f"widget_brief_{name}.xml")
