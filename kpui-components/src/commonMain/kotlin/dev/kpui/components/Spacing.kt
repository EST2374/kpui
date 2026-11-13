package dev.kpui.components

import dev.kpui.Px
import dev.kpui.Styled
import dev.kpui.gap
import dev.kpui.gapX
import dev.kpui.gapY
import dev.kpui.h
import dev.kpui.m
import dev.kpui.maxH
import dev.kpui.maxW
import dev.kpui.mb
import dev.kpui.minH
import dev.kpui.minW
import dev.kpui.ml
import dev.kpui.mr
import dev.kpui.mt
import dev.kpui.mx
import dev.kpui.my
import dev.kpui.p
import dev.kpui.pb
import dev.kpui.pl
import dev.kpui.pr
import dev.kpui.pt
import dev.kpui.px
import dev.kpui.py
import dev.kpui.rounded
import dev.kpui.roundedB
import dev.kpui.roundedT
import dev.kpui.size
import dev.kpui.w

// The spacing scale: the styling functions for gaps, padding, margin, sizes and radii, taking
// steps of `theme.metrics.spacingUnit` instead of a length. `gap(2)` is 8 px with the default
// unit of 4 px, `gap(8.px)` is 8 px with any. They live here and not in kpui-core because the
// unit belongs to the theme. It is read when the call runs, which is while a view renders (or,
// in `hover { }` and the like, while it is laid out), so a theme with another unit applies to
// everything, as its colours do.

private fun scale(steps: Int): Px = theme.metrics.spacingUnit * steps

/** Gap between children on both axes, in steps of the theme's spacing unit. */
fun <S : Styled> S.gap(steps: Int): S = gap(scale(steps))
fun <S : Styled> S.gapX(steps: Int): S = gapX(scale(steps))
fun <S : Styled> S.gapY(steps: Int): S = gapY(scale(steps))

/** Width in steps of the theme's spacing unit: `w(10)` is 40 px by default. */
fun <S : Styled> S.w(steps: Int): S = w(scale(steps))
fun <S : Styled> S.h(steps: Int): S = h(scale(steps))
fun <S : Styled> S.size(steps: Int): S = size(scale(steps))
fun <S : Styled> S.size(width: Int, height: Int): S = size(scale(width), scale(height))
fun <S : Styled> S.minW(steps: Int): S = minW(scale(steps))
fun <S : Styled> S.minH(steps: Int): S = minH(scale(steps))
fun <S : Styled> S.maxW(steps: Int): S = maxW(scale(steps))
fun <S : Styled> S.maxH(steps: Int): S = maxH(scale(steps))

/** Padding on all sides, in steps of the theme's spacing unit. */
fun <S : Styled> S.p(steps: Int): S = p(scale(steps))
fun <S : Styled> S.p(vertical: Int, horizontal: Int): S = p(scale(vertical), scale(horizontal))
fun <S : Styled> S.px(steps: Int): S = px(scale(steps))
fun <S : Styled> S.py(steps: Int): S = py(scale(steps))
fun <S : Styled> S.pt(steps: Int): S = pt(scale(steps))
fun <S : Styled> S.pr(steps: Int): S = pr(scale(steps))
fun <S : Styled> S.pb(steps: Int): S = pb(scale(steps))
fun <S : Styled> S.pl(steps: Int): S = pl(scale(steps))

/** Margin on all sides, in steps of the theme's spacing unit; negative steps pull inwards. */
fun <S : Styled> S.m(steps: Int): S = m(scale(steps))
fun <S : Styled> S.mx(steps: Int): S = mx(scale(steps))
fun <S : Styled> S.my(steps: Int): S = my(scale(steps))
fun <S : Styled> S.mt(steps: Int): S = mt(scale(steps))
fun <S : Styled> S.mr(steps: Int): S = mr(scale(steps))
fun <S : Styled> S.mb(steps: Int): S = mb(scale(steps))
fun <S : Styled> S.ml(steps: Int): S = ml(scale(steps))

/** Corner radius in steps of the theme's spacing unit. */
fun <S : Styled> S.rounded(steps: Int): S = rounded(scale(steps))
fun <S : Styled> S.roundedT(steps: Int): S = roundedT(scale(steps))
fun <S : Styled> S.roundedB(steps: Int): S = roundedB(scale(steps))
