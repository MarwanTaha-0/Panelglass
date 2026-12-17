# Cleaning: the speed work and the way back

The Studio's clean pass was measured, not guessed at, before anything in it was changed. This page is the record: what
the baseline is, what each optimisation is, which ones survived the hash test, and how to put the code back exactly as
it was.

## The baseline

**`00fbcf84`** is the known-good clean pass: everything from 0.8.13 plus the backup, share-log and one-file work, green
on run 49769702933 (all eight jobs). Every optimisation below is one commit on top of it, in this order, so any single
one can be taken back on its own.

To put the whole pass back exactly as it was, on the branch:

    git revert --no-commit 00fbcf84..HEAD
    git commit -m "Put the clean pass back to the 00fbcf84 baseline"

To take back one optimisation, revert that one commit. To look at the baseline's code without touching the branch:

    git show 00fbcf84:core/render/src/main/kotlin/com/smnexstudio/panelglass/core/render/PageCleaner.kt

Nothing here was published: no tag, no release. The branch is `val-sheets-save`; `mihon-batch` and `main` are not
touched by this work.

## The hash test

`CleanGoldenTest` cleans thirteen fixed pages through the same code the batch runs (the eraser, the mask fallback, the
stroke paths, with no cleanup model installed) and hashes every pixel of each result. The hashes were recorded from the
baseline commit and are compared on every run: a page whose hash changes is a page whose pixels changed.

It also records, per page, which erase path and which stroke kind the cleaner took (`clean-paths.txt`), because a hash
that does not move says nothing about a path no page walks. The first nine pages reached the balloon fill and the ray
fill only - `mask=0` on all of them - so a green run was silent about the flat mask, the halo and both stroke kinds.

| page | what it holds |
| --- | --- |
| `balloon-flat` | a flat balloon over hatched art: the container fill |
| `balloon-half` | a polygon over half the text: the fill stops at the polygon |
| `free-paper` | free text on the hatching above a balloon: the halo test refuses a textured surround, so the flat mask |
| `free-art` | free text over hatched art: the ray fill |
| `mask-hatch` | free text over dense hatching: the ray fill smears, the eraser refuses, the flat mask goes down |
| `halo-panel` | free text on a flat white panel: the halo fill |
| `sfx-replace` | a sound effect set to Replace: the free path with a sound effect's own mask growth |
| `dismissed` | a dismissed bubble and a sound effect set to Keep: nothing is touched |
| `tiny-shape` | a two-pixel shape: the smallest crop the pass will take |
| `strokes` | one Clean stroke and one Restore stroke on the same page |
| `stroke-restore-only` | a Restore stroke and nothing else: the pass works on a copy and builds a second bitmap |
| `stroke-clean-only` | a Clean stroke and nothing else |
| `no-bubbles` | a page with nothing to clean at all |

Every path is reached by some page, and `everyPathIsReachedBySomePage` fails if one stops being reached: in run
49813147414 the totals were `fill=4 inpaint=2 halo=1 mask=2 strokeClean=2 strokeRestore=2`.

The stroke counts come from the cleaner itself, not from the fixture list: a page that carries a stroke and a page that
applies one are not the same thing, and the first version of this check could not tell them apart.

What the test does not cover: the cleanup model (LaMa) is not installed in a unit test, so the paths where it runs are
proved by the equivalence tests beside each change instead, and the bitmap in-place path is covered by
`PageCleanerBitmapTest`. The PNG encode is not part of the clean's pixels: it is unchanged code, and its bytes follow
from the pixels it is handed.

## The optimisations

Each one is its own commit, in the order the user was given them. A hash that moved means the commit is fixed or
dropped, and this table says which and why.

| # | what | status |
| --- | --- | --- |
| 1 | reuse the read pass's decode instead of decoding the page twice | not taken, see below |
| 2 | the eraser's extra crop copy, and the original crop on the container path | kept: all thirteen hashes unchanged, run 49781731433 |
| 3 | the free path's second grey pass, over the mask's bounds instead of the whole crop | kept: all thirteen hashes unchanged, run 49783400639 |
| 4 | the flat mask's per-pixel point-in-polygon test, replaced by a scanline fill | kept: all thirteen hashes unchanged, run 49813147414 |
| 5 | the model path's second polygon test and its 7x7 growth, replaced by a separable one | kept: all thirteen hashes unchanged, run 49813147414 |
| 6 | the bubble list read three times a page, read once | kept: all thirteen hashes unchanged, run 49813147414 |
| 7 | the per-page sound-effect check, skipped when no sound effect was replaced | dropped, see below |

**1 is not a pixel question and is not being taken.** The read pass, the translate pass and the clean pass are three
separate loops over the chapter, so reusing the read pass's decode means holding every page's bitmap from the first loop
until the third: the whole chapter in memory, which is the thing the 0.8.13 work removed. The alternative is one loop
that reads, translates and cleans each page in turn, which changes where the batch's pauses, its retries and its
progress reporting land. That is a structural change and the user's call, not something to slip in under a speed fix.

**7 is dropped, and not for a hash reason.** The check compares the replaced-sound-effect set before and after a clean to
catch a bubble that became one mid-clean. Skipping its read means deciding nothing changed without looking, and the
cheaper SQL version of it just restates `replacesSfxArt` - a correctness risk for a few hundred microseconds a page.

## The campaign

`CleanMatrixTest` is the second half: the baseline's own code, compiled beside this branch's, over a matrix of ten shape
classes and the six consuming paths, every pixel compared. The baseline files live in `baseline/` in the test source set,
copied from `00fbcf84` with only the package line and two imports changed, and their SHA-256 is pinned by the test so the
reference cannot be edited to make a difference go away.

Run 49817430662: 60 cells, 60 compared, 0 differing. Per path, with the number of shapes that actually took the path:

| path | cells | differing | took the path |
| --- | --- | --- | --- |
| container fill | 10 | 0 | 10 |
| halo fill | 10 | 0 | 8 |
| ray inpaint | 10 | 0 | 10 |
| rejected, then flat mask | 10 | 0 | 10 |
| stroke clean | 10 | 0 | 10 |
| stroke restore | 10 | 0 | 10 |

Two halo cells took a different path: the shape clipped by the crop bounds has the halo ring cut by the crop, so the
surround is not even and the eraser refuses it, and the tiny shape's crop is too small to measure a ring at all, so it
falls to the ray fill. Both are reported as not-halo rather than counted as coverage, and the path is still reached by
the other eight shapes.

`theModelIsHandedTheSameMaskAsBefore` covers what the matrix cannot: the real model needs its weights, so a fake one
records the mask it is handed. That is the branch item 5 rewrote, and a mask that differs is the optimisation changing
what the model sees. `theComparisonCatchesADifference` proves the comparison itself: one pixel changed has to be found,
named by its coordinates, and counted.

## The per-page line

The line the pass writes now carries its own split, so the gain is visible step by step:

    clean WxH bubbles=N strokes=N ms=total decode=.. trace=.. pixels=.. erase=.. lama=.. png=.. other=.. fill=.. inpaint=.. halo=.. mask=.. strokeClean=.. strokeRestore=..

`other` is the total minus the parts that are timed: the database work, the scaling of bubbles and strokes, and the
mark. It is there so the numbers add up rather than leaving a gap that could be mistaken for one of the steps.
