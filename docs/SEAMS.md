# Seams

A chapter is read as a series of page images, but the pages were often one image sliced in two. A **seam** is the
boundary between two slices of one page, and something drawn across it - a line of lettering, a sound effect - is cut in
half. The seam module (`core/ocr/src/main/kotlin/.../core/ocr/seam/`) finds those boundaries so the unit that translates a
page can carry the cut element with it.

Nothing is wired to the app yet: every threshold in `SeamConfig.UNSET` is zero, and an unset config makes the detector
answer `SKIPPED`, so the app behaves exactly as it did before.

## The three conditions

Each condition is asked in order, and each can only reject.

- **C1 - ink on both boundary rows.** At least `minInkPx` (8) ink pixels on each of the two rows that face each other,
  and their ink spans within `spanTolerancePx` (8) at both ends, so the two sides sit in one horizontal band. A span
  ignores its two outermost ink columns (`spanEdgeTrim`): two stray pixels otherwise moved 018-019's span by thirteen
  pixels over lettering that spans 21..312.
- **C2 - the two rows agree column-wise.** The Pearson correlation of the two rows' luminance profiles, vetoing below
  `minRowCorrelation` (0.80). **This must run on luminance, never on the contrast mask:** on the mask the four real cuts
  score 0.739 / 0.435 / 0.618 / 0.512 and a pair that is not a seam at all scores 0.942. On luminance the same four score
  0.911 / 0.977 / 0.957 / 0.964, and a pair that is not a seam has a flat row with no profile to correlate.
- **C3 - the crossing component continues.** At least `minContinuationPx` (10) of its ink within `continuationRows` (2)
  rows on each side of the seam, and its two column footprints overlapping at `minFootprintOverlap` (0.80) within
  `footprintTolerancePx` (20).

**Ink** is a pixel far from its local background (a box blur of radius 2) **or** far from the page's own background
estimate (the median luminance of the strips). The local form is what makes white lettering on a black bubble and black
lettering on a white one the same case. The global form is what stops a large dark panel from vanishing: on its own, the
local form produces no ink inside a big dark region, and that caused five of the six misses in the 140-boundary
validation. A blank page has no ink under either form.

## The element is a text line, not a component

C3 finds ink. The thing the unit carries is a **text line**, so crossing components are mapped onto the lines found
around the seam (`SeamLineMapper`). A component that belongs to no line is art: it is not carried as text, but the
boundary is still a **seam** and answers `CUT`, because a page cut through a drawing is still one page. Art cuts are 58
of the 84 cut boundaries in the validation, so reporting them as clean would throw away most of the recall.

One crossing line is `CUT` with that line; more than one (`maxTextCrossings`) is `AMBIGUOUS`, and the verdict names the
boundary so the case can be found again. In the 140-boundary validation exactly one boundary cut two separate text elements (378 40-41, a word on the
left and a sound effect on the right); v1 bails out on it rather than guessing.

A box taller than `maxLineHeightShare` (0.82) of the page height is a **compute guard**, not a semantic cap: measured
elements reach 0.434 of page height at the median, 0.819 at p90 and 1.000 at the maximum, so a cap on what an element may
be would clip real ones. When the guard is hit the boundary is left as it is today, with a reason.

## Validation

140 hand-labelled boundaries (152 labelled, 12 UNSURE excluded), scored as built: CUT precision 1.000 (no false
positives), recall 0.929 (six misses, all art, none a text seam): 377 20-21, 21-22, 30-31, 42-43, 54-55 and 76-77. Five
were the empty-edge mask case and one was C2 at 0.811 against a 0.85 bar, which is why C2 is now a veto at 0.80. Thresholds are set from that labelled set, never from the seven fixtures, which exist to pin the
logic: four cut pairs must read `CUT`, the blank pair and a blank page edge must read `CLEAN`.

## The read stage runs on every seam

Shape alone found 11 of the 26 text seams (recall 0.42). The OCR pass must therefore run on **every** seam the detector
reports, not on a sample of them, and this must not be optimised into a sample later: the seam detector's job is to say
where to look, not to decide which seams are worth reading.
