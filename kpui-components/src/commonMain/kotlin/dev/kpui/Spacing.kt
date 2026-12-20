package dev.kpui

// The spacing scale: the styling functions for gaps, padding, margin, sizes and radii, taking
// steps of `theme.metrics.spacingUnit` instead of a length. `gap(2)` is 8 px with the default
// unit of 4 px, `gap(8.px)` is 8 px with any. They live here and not in kpui-core because the
// unit belongs to the theme. It is read when the call runs, which is while a view renders (or,
// in `hover { }` and the like, while it is laid out), so a theme with another unit applies to
// everything, as its colours do. A number with a fraction is a part of a step, for what lies
// between two of them: `gap(1.5f)` is 6 px by default, as Tailwind's `gap-1.5` is.

private fun scale(steps: Int): Px = theme.metrics.spacingUnit * steps

private fun scale(steps: Float): Px = theme.metrics.spacingUnit * steps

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

// ---------------------------------------------------------------------------------------------
// Parts of a step
// ---------------------------------------------------------------------------------------------

/** Gap between children in steps and parts of a step: `gap(1.5f)` is 6 px by default. */
fun <S : Styled> S.gap(steps: Float): S = gap(scale(steps))
fun <S : Styled> S.gapX(steps: Float): S = gapX(scale(steps))
fun <S : Styled> S.gapY(steps: Float): S = gapY(scale(steps))

/** Width, height and their limits in steps and parts of a step. */
fun <S : Styled> S.w(steps: Float): S = w(scale(steps))
fun <S : Styled> S.h(steps: Float): S = h(scale(steps))
fun <S : Styled> S.size(steps: Float): S = size(scale(steps))
fun <S : Styled> S.size(width: Float, height: Float): S = size(scale(width), scale(height))
fun <S : Styled> S.minW(steps: Float): S = minW(scale(steps))
fun <S : Styled> S.minH(steps: Float): S = minH(scale(steps))
fun <S : Styled> S.maxW(steps: Float): S = maxW(scale(steps))
fun <S : Styled> S.maxH(steps: Float): S = maxH(scale(steps))

/** Padding in steps and parts of a step. */
fun <S : Styled> S.p(steps: Float): S = p(scale(steps))
fun <S : Styled> S.p(vertical: Float, horizontal: Float): S = p(scale(vertical), scale(horizontal))
fun <S : Styled> S.px(steps: Float): S = px(scale(steps))
fun <S : Styled> S.py(steps: Float): S = py(scale(steps))
fun <S : Styled> S.pt(steps: Float): S = pt(scale(steps))
fun <S : Styled> S.pr(steps: Float): S = pr(scale(steps))
fun <S : Styled> S.pb(steps: Float): S = pb(scale(steps))
fun <S : Styled> S.pl(steps: Float): S = pl(scale(steps))

/** Margin in steps and parts of a step; negative steps pull inwards. */
fun <S : Styled> S.m(steps: Float): S = m(scale(steps))
fun <S : Styled> S.mx(steps: Float): S = mx(scale(steps))
fun <S : Styled> S.my(steps: Float): S = my(scale(steps))
fun <S : Styled> S.mt(steps: Float): S = mt(scale(steps))
fun <S : Styled> S.mr(steps: Float): S = mr(scale(steps))
fun <S : Styled> S.mb(steps: Float): S = mb(scale(steps))
fun <S : Styled> S.ml(steps: Float): S = ml(scale(steps))

/** Corner radius in steps and parts of a step. */
fun <S : Styled> S.rounded(steps: Float): S = rounded(scale(steps))
fun <S : Styled> S.roundedT(steps: Float): S = roundedT(scale(steps))
fun <S : Styled> S.roundedB(steps: Float): S = roundedB(scale(steps))
