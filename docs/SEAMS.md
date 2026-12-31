# Seams

A chapter is read as a series of page images, but the pages were often one image sliced in two. A **seam** is the
boundary between two slices of one page, and something drawn across it - a line of lettering, a sound effect - is cut in
half. The seam module (`core/ocr/src/main/kotlin/.../core/ocr/seam/`) finds those boundaries so the unit that translates a
page can carry the cut element with it.

The module is wired to the app and switched by the user's own setting. A run builds the pass with the provisional
thresholds (`SeamConfig.PROVISIONAL`, `SeamOwnershipConfig.PROVISIONAL`), hands it the comic text detector the rest of the
Studio uses, and reads the chapter's boundaries before translating any page; with the switch off nothing here runs and a
chapter translates exactly as it did before the feature. An unset config still answers `SKIPPED` - the detector's
thresholds are the only thing that decides whether a boundary is looked at, and they live in one place.

## The three conditions

Each condition is asked in order, and each can only reject.

- **C1 - ink on both boundary rows.** At least `minInkPx` (8) ink pixels on each of the two rows that face each other,
  and their ink spans sharing at least `minSpanOverlap` (0.50) of the shorter one, so the two sides sit in one horizontal
  band. A span ignores its two outermost ink columns (`spanEdgeTrim`): two stray pixels otherwise moved 018-019's span by
  thirteen pixels over lettering that spans 21..312.

  A +/-8 px tolerance on each end of the span, as first specified, was measured over the 140 boundaries and rejected
  nine real cuts (377 10-11, 27-28, 28-29, 30-31, 51-52, 53-54, 378 25-26, 38-39, 66-67; end differences 14 to 175 px)
  while buying no precision, because nothing else rejects those boundaries. Overlap is what "one band" needs; equal
  extents is not.
- **C2 - the two rows agree column-wise.** The Pearson correlation of the two rows' luminance profiles, vetoing below
  `minRowCorrelation` (0.80). **This must run on luminance, never on the contrast mask:** on the mask the four real cuts
  score 0.739 / 0.435 / 0.618 / 0.512 and a pair that is not a seam at all scores 0.942. On luminance the same four score
  0.911 / 0.977 / 0.957 / 0.964, and a pair that is not a seam has a flat row with no profile to correlate.
- **C3 - the crossing component continues.** At least `minContinuationPx` (10) of its ink within `continuationRows` (2)
  rows on each side of the seam, and its two column footprints overlapping at `minFootprintOverlap` (0.80) within
  `footprintTolerancePx` (20). A component that reaches both page edges within `pageEdgeMarginPx` (3) is a band - the
  join itself or a panel edge - and does not count: exactly one boundary in 140 turns on such a component (377 66-67,
  one component spanning x0..939, not cut) and none of the 84 cut boundaries needs one.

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

140 hand-labelled boundaries (152 labelled, 12 UNSURE excluded). The build before these changes scored precision 1.000,
recall 0.929, with six misses (377 20-21, 21-22, 30-31, 42-43, 54-55, 76-77): five were the empty-edge mask case and one
was C2 at 0.811 against a 0.85 bar.

The current build, re-scored on both chapters with the rules above: **TP 84, FP 1, FN 0, TN 55 - precision 0.988, recall
1.000**. The single false positive is 377 72-73, the boundary the labeller corrected to NOT CUT after a numeric audit.
Its ink is four pale vertical speed-line streaks (component luminance 134..224 on a 255 page) that continue 16 rows on
each side of the join with footprint overlap 1.00 and a row correlation of 0.975. No pixel rule separates it from a real
cut: raising the contrast threshold to 90 keeps it, and requiring strongly-inked pixels (|luminance - background| >= 100)
would drop it only by also dropping the five dark-region cuts, whose pages are dark enough that no pixel differs from the
background by 100. It is a boundary where pale art genuinely continues across a page join, and it is left in place rather
than tuned away. Thresholds are set from that labelled set, never from the seven fixtures, which exist to pin the
logic: four cut pairs must read `CUT`, the blank pair and a blank page edge must read `CLEAN`.

## Ownership: does a seam own a unit?

The detector says where something crosses. Ownership says what it is, and it runs the app's text detection on **every**
detected seam. The element is a text line, and a seam owns a unit when any of these holds:

1. two recognised lines sit against the row on either side and overlap horizontally - the text itself is split - and the
   unit's box is the pair;
2. a line's box reaches the seam row within `seamMarginPx`;
3. a line's own crossing ink crosses the row although its box stops short, within `seamMarginPx` of it: a descender or a
   punctuation mark;
4. sound-effect lettering, and only when the SFX setting carries it and the missed-text pass actually found it. Never
   guessed.

What the unit is worth is then a count of letters - letters and digits, nothing else, and a failure counts as none.
The ladder has three steps: **no letters builds nothing anywhere**, not even inside a balloon, because a unit whose line
is nothing is one the run would pay for and could not letter; **one to three letters build only inside a balloon**; and
**four build anywhere**, the number that separates a word from what the reader makes of a sound effect it misread. The
same ladder is applied again in the read pass, to the line the crop actually gives back, so the two stages cannot drift.

Doubt resolves the other way here than it does in detection. Detection doubt means not cut, because a false cut costs a
whole element. Ownership doubt means unit, because a false unit costs one small item while a false single owner
reproduces the broken line this work exists to fix.

**377 72-73, the detector's one false positive, owns nothing.** Its ink is pale speed lines and it carries no text line,
so ownership produces no unit, the page is untouched, and the whole cost of the false positive is one wasted check. It is
not worth a rule that would also drop the five dark-region cuts.

## The read stage runs on every seam

Shape alone found 11 of the 26 text seams (recall 0.42). The OCR pass must therefore run on **every** seam the detector
reports, not on a sample of them, and this must not be optimised into a sample later: the seam detector's job is to say
where to look, not to decide which seams are worth reading.

## The page gives up the box the unit owns

A seam unit's text is sent once, with the unit, never twice. The page's own request excludes it through the ignore list
at the region source that found it: `planSeamExclusion` sorts a page's regions against the unit's box, and
`DetectionStage` applies it in both of its entries (`detectAll` and `detectTiled`), which the batch's whole-page
detection (`detectStudioPage`) goes through. The exclusion is a box the detector is told to ignore, never blanked pixels:
blanking would erase ink the page still owns and would leave a hole if the unit failed.

A region that reaches more than `SEAM_MERGE_SLACK_PX` past the unit's box holds a line that is not the seam's, because
the detector put both in one box. That region stays with the page and the unit for that boundary is dropped
(`SeamRegionPlan.seamTextMerged`): the page translates exactly as it does today rather than losing a line, and the seam is
skipped rather than duplicating text.

Two region sources are not wired yet, and neither changes what a batch sends today:

- the reader's viewport. Its bitmap is a window onto the page and the unit's box is in the page's own rows, so the box
  cannot be placed until the viewport carries its page offset;
- a box the user draws in the Studio. That box is what the user asked to read, so a seam's claim does not override it.

## The line is one line of the chapter

A unit's line is translated once, with its host page, and it belongs to the chapter in the place the chapter has it:
after every region of that page that ends above the join (`seamReadingSlot`). `withSeamPair` puts the pair into that slot
of the page's context pairs, so the next page reads it once as continuity and the automatic glossary files it once,
between the host page's own lines and the next page's. A seam that came back with nothing legible adds no pair: an empty
line would read as a sentence the page does not have.

The unit's reading never enters the page cache: `SeamJob.result` carries it, the page's own list and its cached entry hold
the page's regions only, so a cache hit for the page can never serve the seam's line twice or serve a stale one.

The glossary's filing reads the same rows: `StudioRepository.captureLines` takes the chapter's bubbles in page and
reading order and merges the chapter's seam rows in at the slot each one sits at, so a line a join carried is filed with
the chapter's own lines rather than left out of the automatic glossary.

## What the corpus says about ink no balloon holds

The numbers below come from the offline port of the detector and the ownership rules, run over the 451 boundaries of six
chapters (377-382, every page 940 px wide). They are **not** a measurement taken by the app, and nothing in the code
enforces or asserts them: they are here so a later change can be read against what the chapters actually hold.

- 1359 crossings over 451 boundaries.
- 194 of them have their ink inside something the reader will letter or erase (a balloon, a caption, free lettering).
- **1165 of them are ink no balloon holds.** Of those, 969 are on boundaries the geometric policy refuses, and a strict
  filter of four letters or more on the crop leaves five - every one of them art with a hallucinated string over it
  (eyelashes, a panel edge, drawn lettering, a face, a bubble edge). The real text crossings sit on the boundaries the
  policy already builds units for.

So on these chapters the short-line floor is what keeps invented lines off the art, and the exposure counter in the read
pass exists to leave the same denominator behind for a chapter nobody has measured.
