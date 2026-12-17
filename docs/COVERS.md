# The cover grid

Where a series' cover pictures come from, what decides which ones are shown, and what the numbers in the code mean.

## The chain

Six sources, asked in this order, two tiles each, then the gap filled from whatever the catalogues offered beyond
their two:

| # | source | kind | what it answers |
| --- | --- | --- | --- |
| 1 | AniList (`type:MANGA`) | manga | romaji + English titles, synonyms, year, a `large` cover |
| 2 | AniList (`type:ANIME`) | anime | the same query with one argument changed |
| 3 | MangaDex | manga | a title map and a `cover_art` relationship; the picture's address is built from the id and file name |
| 4 | Kitsu manga (`/manga`) | manga | `canonicalTitle`, `titles`, `startDate`, `posterImage` |
| 5 | Kitsu anime (`/anime`) | anime | the same shape as its manga side |
| 6 | Shikimori | anime | `name`, `russian`, a poster **path on its own host**, and one shared placeholder for entries with no poster |

Two from each is deliberate. AniList is asked for 25 results, and without a per-source cap one generous answer would take
the whole grid - which is also why the anime pass is second rather than last: behind three manga catalogues it would run
only when they came back short.

Shikimori is the loosest of the four searches (it answers "Tomb Raider King" with a different series), so its results are
kept only when the name really is the series'. Its own terms require the application's name in the `User-Agent` and
forbid imitating a browser; its limits are five requests a second and ninety a minute.

## What decides a tile

`CoverPicker` decides, one candidate at a time, and the grid draws each tile the moment it is accepted:

1. the same catalogue entry (same catalogue, same id) is refused;
2. the same image address is refused;
3. the same **picture** is refused, compared by `CoverHash` - unless the second copy is the sharper one, in which case
   it takes the place of the tile it repeats and the grid does not grow (below);
4. a picture that cannot be decoded is refused, so it leaves no hole - the next candidate takes the place;
5. the grid stops at six.

The name decides nothing. The same series under two catalogues' names is two tiles, which is what the user asked for; the
picture is what refuses a repeat.

## Which copy of a picture stays

The catalogues serve one artwork at different sizes, and the small copy is often the one that arrives first. The rule is
to keep the better copy rather than the first one: a repeat that is sharper than the tile it repeats is drawn in that
tile's place, so the grid still shows one tile for the picture and it is the sharpest copy of it the search saw.

Sharper is the picture's own pixel area first (width times height, the size it was served at), then the bytes it arrived
as. Equal on both counts is not sharper, so the copy already on the grid keeps its place and the grid does not flicker
between two copies that cannot be told apart. A tile can therefore change a moment after it appears, which is the price
of deciding a repeat only once the second picture is known; it is redrawn where it is, never added beside itself. Prints are cached by address for the life of the process, so a second open or a
retry costs no hashing.

## The print, and why the threshold is 10

`CoverHash` is a 64-bit dHash: the picture reduced to nine columns by eight rows of mean brightness, each sample compared
with the one to its right, plus the aspect ratio. Measured on real covers:

| change to the same artwork | bits of 64 that move |
| --- | --- |
| re-encoded, resized to 100 / 200 / 300 / 512 px | 0-1 |
| brightness or contrast +15% | 0-1 |
| 3% cropped off | 2-5 |
| 8% cropped off | 6-17 |
| a 6%-tall watermark band added | 2 |
| **two different covers of the same series** | **22-32** |

Ten bits sits in the gap. A flat picture hashes to all zeros or all ones, so a print with no shape in it never decides
that two covers are one: a hash carrying no information must not hide a tile.

What still slips through: art framed very differently (an 8% crop on both axes reads as a different picture), a redrawn
or "remastered" version, and two nearly flat covers whose 8x8 shapes coincide - which the aspect-ratio check and the
degenerate rule make unlikely but not impossible.

## The cache

One answer per normalised series name, kept for the life of the process, and one print per picture address. An answer is
remembered only when it is complete: enough candidates arrived to fill the grid after repeats, or every catalogue asked
answered. "Try again" bypasses the cache and asks the catalogues again - a button that re-shows the same short answer
cannot make the grid fuller.

## Not a source

Jikan (the unofficial MyAnimeList API) was considered and is **not** in the app. It did not answer on four independent
networks at the time it was checked (16 Dec 2026): its host resolved but never completed a TLS handshake, while its docs
host answered normally. A source that silently fails is worse than three that work.
