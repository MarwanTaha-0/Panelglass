# Changelog

User-visible changes to Panelglass. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and
versions follow [Semantic Versioning](https://semver.org/). A pull request adds its entry under **Unreleased**; at
release time a maintainer renames that heading to the version and date (see CONTRIBUTING › Releases). The release
workflow publishes the version's section as the GitHub Release notes.

## [0.10.4] - 2027-01-02

### Changed

- **A join's unit runs the page's own path, end to end** (Studio › a chapter, Studio › the export): the unit was a case of its own at every stage - a region assembled from the two halves of a line, a shape rebuilt as the box's four corners when it was drawn, a style borrowed from whichever bubble of the page still covered it, and a clean that was the page's call without its timing. It is a page between two pages now, and it takes the page's path at each step: one reading - the detector on its own canvas - gives the region, the lines and the size a page bubble of the same balloon gets, so a line the join cuts through is one line and not two shorter halves dragging the average down; the pass keeps the outline it traced and the style the line is lettered with on the layer, and the export draws from them instead of from a rectangle. A layer written before that keeps the old path exactly, and the run says which of the two it took.
- **A unit's clean is counted like a page's** (Studio › a chapter, the run's log): the unit's canvas is cleaned through the same timed clean a page goes through, so a unit whose clean erased nothing says so with the eraser's own numbers - fills, masks, rejected and none - beside the pixel count, instead of leaving a number with no reason next to it.
- **The run's log says where a unit's half was placed, and what a retry that only wrote did** (the run's log): the export drew each half at a column and inside a band whose size it never named, so a half that landed in the wrong place could not be found in the log at all; and a retry on a chapter that needed nothing but writing said nothing, so a press that changed nothing read as a press that did nothing.
- **A press on a unit asks the engine the way a page bubble does** (Studio › a chapter): the retry built a region of its own - no lines, no shape, the default kind - called the engine with an empty context and took the first string of the reply. It now asks with the region the layer kept, the page's context before the join, and the answer applied the way a bubble's answer is.

### Fixed

- **Retry on a join answers that join, and does not run the chapter again** (Studio › a chapter): the press queued the chapter for a fresh run, which re-read the pages the unit joins and cleared the stages of every page behind them - so a chapter that was finished and reviewed went back to being work in progress over one line. The press answers the unit in place, and the chapter keeps what it had.
- **The line a press stores is the geometry the pass measured** (Studio › a chapter): the press recomputed the crop and the cleaned half from what it had, which was nothing the pass had measured. The pass leaves the unit's crop, its balloon and its cleaned half on disk for the unit it could not answer, and the press adds the line to that layer - one record per unit, and nothing recomputed.
- **A unit's line is held inside the balloon it belongs to** (Studio › the export): the readable floor won over the fit unconditionally, so a unit could be lettered larger than the space its balloon has - the one defect the floor was never meant to cause. The line always fits inside the balloon's own boundary now, and the floor only decides how small it may get.
- **A unit that answered nothing says why, in one line** (the run's log): a press that refused the unit - the page gone, no row, the page below gone, the chapter's engine not ready, the band not cut, the box outside the band, the reader finding no text, the engine answering no line - left nothing in the run's log at all. Each refusal names itself now, so a press that stored nothing is never a press nobody can explain.

## [0.10.3] - 2027-01-01

### Changed

- **A join's unit is the balloon, not a band of the page** (Studio › a chapter, Studio › the export): the unit used to be the strip the scan planned - the page's whole width and a few dozen rows around the join - so the balloon was a sliver of a page-wide band, and everything measured off it (the crop, the clean, the lettering) was measured off the wrong shape. The unit is now the balloon the join crossed: its own columns plus the cleaner's margin either side, read at full resolution from both pages, cleaned as one balloon, and placed back where it was cut at exactly its own size. A balloon off to one side of a wide page is cut at its own columns and not at the page's.
- **A unit's canvas is cleaned inside the balloon's outline, not inside its box** (Studio › a chapter): the page's own bubbles have always been cleaned inside the outline the cleaner traces, and the unit was the one thing that was not - its box was erased and inpainted as a rectangle, which is the rectangle over the balloon this whole pass exists to remove. The unit is cleaned the same way a bubble is, and a balloon is only cleaned when a line actually replaces it.
- **A unit's region carries what a page bubble's region carries** (Studio › a chapter): the region a unit's translation was built from had a box and nothing else - no lines, no glyph mask, no background or foreground colour, no kind, no angle - and every one of those gaps showed up downstream as a rectangle, a wrong size or a wrong colour. It now carries the same facts a page's own bubble carries, measured on the page: the kind the bubble had, and the style stored on the page, with the readable floor only as a fallback when the page has none.
- **The reader is handed the page's own pixels, and the fill is the balloon's own colour** (Studio › a chapter): the crop the reader and a picture engine were given was the canvas's luminance, so a coloured balloon was a grey picture to both. The crop is ARGB now, and the fill drawn under a line is the balloon's own colour rather than a grey of its luma - a dark balloon no longer comes back with dark lettering on a dark fill.
- **A dark balloon is traced by its own colour** (Studio › a chapter): the balloon's outline was traced by luma, so a balloon whose paper is dark and whose art behind it is also dark lost its outline and was cleaned as its box. The trace follows the balloon's own colour, with a colour gap, a ladder of candidates and a guard for a balloon that runs off the page's edge.
- **A unit is lettered in its balloon at a readable size** (Studio › the export): the readable floor now wins over the source-size cap, so a unit is not lettered at a size nobody can read because its source line was short, and a unit fills the rows it was given instead of the whole balloon.
- **The run's log says what a unit did** (the run's log): which style its line was lettered with, when it fell back to the strip band because its element was most of the page, when its canvas could not be read, and whether it was cleaned inside the balloon's outline or inside its box. A unit that changed size or style is a fact in the log now, not a mystery in the export.
- **A unit is read after the units are known and before anything is translated** (Studio › a chapter): the read used to sit inside the translating pass, behind a page that had not been translated yet - so a page the cache answered never read its unit at all, and the unit came back later as a call of its own. The unit's own clean now happens between its two pages, in the clean pass.

### Fixed

- **A unit's container is placed by the place its canvas was cut, and by nothing else** (Studio › a chapter): the region a unit's translation is built from is mapped from the page's own rows through the origin recorded where the crop was cut. Without it the container was placed as though the canvas began at the page's corner, which moved the line off the balloon it belongs to on any unit that was not cut at column zero.
- **A batch is not moved off a model that only asked it to wait** (Studio › a batch): a provider answering "wait" was read as a failure, and the whole batch moved to the next model over an answer that was not a refusal. A wait is a wait, and the run says what did move it off a model when something does.
- **A chapter's cache is keyed on the entry the run started with** (Studio › a chapter): a page inserted in front of a translated page changed every key behind it, so the cache missed and those pages were paid for a second time. The run's own entry is the key, and a cache miss says which model it was keyed under.
- **A failure that stops the whole run says so** (Studio › a batch): a rate limit and a busy provider are the page's own moment and no longer stop the batch, while the failures that are the run's still do - and the log says which of the two a failure was.

## [0.10.2] - 2027-01-01

### Added

- **A join that carried no line is on the chapter's card, in red, with its own two answers** (Studio › a chapter, Studio › the export): the card counted pages and said nothing at all about the joins, so a chapter of seventy-seven translated pages could be missing the line across a join and still read as finished - the run's own log knew it, and the card did not. The card names them now, with a count, in the same words and the same colour a failed page gets, and offers the same two answers: retry every join still without a line (one call each, then one run if that was the last thing the chapter waited on), or ignore them all. A chapter is called done only when its joins carried too, and the count keeps being said while a batch is working through the chapter, because a chapter that is missing joins is not a chapter with nothing to say about them; only the two answers wait for the run to stop. The export refuses a chapter whose join has no line, before it writes a single file, rather than writing the scan's own empty balloon into the library.
- **A balloon that spans a join owns it, even when its lettering stops short of the edge** (Studio › a chapter): a line that ends eight rows above the join on one page and starts eight rows below it on the next is still one line to letter, and the balloon it sits in crosses the boundary. Neither of the two ways a join was decided before could see it - no line of the reader's holds the ink that crossed, because the ink that crossed is the balloon's outline in the columns beside the lettering - so three balloons of chapter 377 owned nothing at all. Lettering on both sides of the join, in the same columns, is the question the balloons answer, and the unit it builds is asked of both pages like any other.

### Changed

- **The unit's box covers the line the join cut through** (Studio › a chapter, Studio › the export): the box came from the two lines that end above the join and start below it, and the line actually cut through its letters belongs to neither, so it was left out. On 60/61 of chapter 377 that dropped thirty columns on one side and forty on the other: the crop the reader and the engine were handed was cut through the middle line's letters, and the ignore box was narrower than the lettering it answers for. The pair of outer lines still decides whether the join owns a unit; the box is those two plus every line between them whose columns meet theirs.
- **A refusal says where the crossing sits and what it missed, and a run says how long it stood in the queue** (the run's log): the line a refused unit writes on its host page was one fixed sentence whatever the reason, so a join refused because its crossing sat on the art read the same as one refused because a balloon held no lettering. It now names the side the crossing sits on, the letters it read and the floor it missed. And a chapter that waits more than a quarter of a second for the one run slot writes how long it waited, in milliseconds, in the app's log, so a card that says "waiting its turn" with nothing on the screen behind it can be answered from the device log instead of guessed at.

### Fixed

- **The unit's line is read from the page's own pixels, never from the canvas after it was cleaned** (Studio › a chapter): the crop the reader was handed was cut from the cleaned canvas, where the page's own cleaner had already erased and inpainted the balloon's lettering - so on a real chapter every unit with an extent read zero letters and was refused as a line no balloon holds, and not one join of chapter 377 ever carried a line. The crop is cut from the page, and the cleaned canvas is only what the export's two halves are made of: the fill colour is sampled from the cleaned canvas where the page was cleaned, and from the crop's own border where it was not.
- **A unit you answered keeps that answer on the run that follows** (Studio › a chapter): a unit you retried kept its line only until the next run looked at the page, which read the join as unanswered again and asked for it a second time; a unit you accepted was asked again in the same way, and the line it came back with was drawn over the answer you gave. Both are looked up before anything is cut or sent now, so your answer costs no call and no clean, and a line that arrives later does not take it back.
- **A unit is recognised by its join where its answer is read and written** (Studio › a chapter, Studio › a series): a unit's id carries the box it was read at, and an ordinary re-read moves that box by a pixel or two - so the same join was a different unit to anything that asked by id. The stored line, the acceptance, the ignore, the failure, the line saved back and the unit a refused carry deletes were all asked that way: a box that moved lost the line, re-asked a join you had answered, wrote a second row for one join whose two halves said opposite things, and could delete a unit you had answered. Those paths match by overlap now, one rule, in one place; a unit's own retry still names the box it was pressed at, because that is the box the press was about.
- **A join you accepted is not cut at all** (Studio › a chapter): an accepted join is your answer about that join, so nothing is cut for it and no clean is spent on it - the export leaves the balloon exactly as the scan had it, on both pages.
- **A batch that stops leaves no chapter saying it is waiting its turn** (Studio › a batch, Studio › a chapter): a chapter whose run was still queued when its batch ended kept a row reading "waiting its turn" with nothing anywhere about to run it - the card offered to pause a batch that was not there, and the chapter could not be started by hand either, because it read as one a batch was about to run. The row is settled when the drive ends, when a cancel stops the batch, and by the job itself if it ends while its chapter is still queued, so no path can leave a queue behind it.
- **A batch's stop is not a stop of your own run, and a finished chapter is not stopped by it** (Studio › a batch): the stop walked the batch's chapters and cancelled whatever run it found - including a chapter you had started yourself, which is your run and not the batch's, and including a chapter that had already finished, whose row was then rewritten as cancelled. It cancels only the runs the batch wrote, and only while they are still going. The same rule now covers the chapter a batch's driver died on: it is stopped with the batch, unless it is yours.
- **Retry on the joins is one press, and it lets go when it is done** (Studio › a chapter): a second press while the first was still asking sent every join's call twice and started a run that found the chapter already running, so the press cost calls and changed nothing. One press at a time now, and the guard is released when the press's job ends, cancellation included.

## [0.10.1] - 2027-01-01

### Added

- **A join is cleaned as one balloon, on the cleaned pixels** (Studio › a chapter, the export): a unit that sits across a join was cleaned as two slices, so the ink the cleaner took off one page was still there on the other, and the halves met at a seam that did not line up. The unit's canvas is cut once per run, the page's own cleaner fills the balloon across the join, and the canvas is written as two halves, one per page. The export draws each half at the column the band was cut at, so the two halves meet where the balloon is and the line is lettered once across both.
- **One geometry for the band and the unit's box** (Studio › a chapter): the band a join is read on and the box the unit is cropped to come from one function now, so the crop is read at the column the band was actually cut at. On a 940/800 pair a wider page's half used to be read seventy columns off, and the picture the unit showed was the wrong strip of the page.
- **A join you do not want, and the answer you can take back** (Studio › a chapter, Studio › a unit): Ignore is offered on every unit, not only on one that failed, because a line you do not want is not a failure. The answer is stored on the unit's row: it survives a restart, a later run that finds a line on the join does not clear it, the run neither plans nor draws an ignored unit, and an ignored unit stops holding its chapter open. Restore is on the unit's own screen and takes the answer back.
- **The unfinished list answers pages and joins in one press** (Studio › a series): a unit is ticked like a page. "Retry the ticked" asks each ticked unit on its own and retries the ticked pages, "ignore the ticked" answers both kinds, and either press starts one run per chapter after every answer has landed - a press that answered a page in one chapter and a join in another used to start two runs, and the second stopped the batch the first had just started. Select-all covers both kinds and clears both, and "retry the ticked pages and accept the rest" is dead while a join is ticked, because it would accept a join you never answered.
- **The unit's own screen opens on the pair you pressed** (Studio › a unit): the screen looked the unit up by its id alone, so a row a re-read had pruned opened on "the unit is not there". The two pages travel with the id now, the screen draws the row the list had, and a unit that changed under it says so - the pair you pressed and the sentence that the pages were read again, with no line - instead of a screen that says the unit never existed. The screen also shows the export's own picture of the unit, composed by the same path the export writes.
- **The run says starting, or waiting its turn** (the run's notification, Studio): the line under the run's title read "waiting for another chapter to finish" in two places where nothing was waiting for another chapter - a run that had not begun, and a chapter waiting its turn in a batch. Both have their own words now, in every language the app speaks.

### Changed

- **A line in another language keeps its own direction** (Studio › a unit): an English line in an Arabic screen put its closing question mark at the front of it, because the paragraph took the screen's direction and the punctuation is a neutral character that follows it. The two lines on that screen are the pages' words, so they take the direction of what they say.

### Fixed

- **A unit that lost its join is forgotten alone** (Studio › a chapter): forgetting was done by page, so a unit that kept its join went with the one beside it that did not. Units are named one by one now, and only a unit whose two pages no longer meet is removed.
- **An ignored join is matched to the join you pressed, not to the pixel** (Studio › a chapter): an ordinary re-read moves a box a few pixels, and matching the stored answer to the hit to the pixel lost your answer the first time the reader saw the page slightly differently. The two boxes have to be mostly the same box, which is the same join and not the one beside it.
- **A bubble at the page's edge loses its last line too** (Studio › the export): the cleaner read the pixels that touch the crop's border as the art outside the balloon, and at the bottom of a page that border is the page's own edge - so a letter touching the last row was kept out of the balloon and never filled, which left a sliver of the original line under the translation. A border that is the page's own edge is not a border now, and the balloon's inside runs to the edge there.
- **A join whose crop came back unreadable is not a failed page** (Studio › a chapter): a unit whose halves gathered but whose canvas held nothing legible is a unit that came back with nothing, not a page to answer - the chapter finishes and is written, and the unit says it came back with nothing rather than as work still owed.

## [0.10.0] - 2026-12-31

### Added

- **A page cut in two is read as one page at the join** (Studio): some chapters arrive as slices of a single picture, so a balloon, a line of dialogue or a drawing sits half on one page and half on the next. Every pass used to work on each slice alone: the bubble was read with half its line, cleaned with half its ink, and the strip of ink left on the other page was never touched. The app now finds the joins, and a join that carries something across it becomes a unit of its own - one element that is cropped from the join, read once, translated once, cleaned across the boundary on both pages, and drawn back over the join with the line set once and cut between the two pages. The boundary is found by the ink that actually crosses it, not by the shape of the page: a join whose ink no balloon holds is a join, and it owns a unit, though a unit no balloon holds has to carry a line worth reading before it is built.
- **The seam switch, in both places it is needed** (Settings › Studio, Studio › a batch): the pass is off until it is switched on. The switch is one stored setting and a batch can carry its own answer, so a batch that reads a chapter of slices can have the pass without changing the setting for everything else. It is labelled in every language the app speaks.
- **A unit has a cell of its own, and a screen of its own** (Studio › a chapter): the unit is drawn apart from the page's own bubbles - its own colour, its own cell in the chapter's grid - and pressing it opens a light screen that shows the crop the join was cut from, its source and its translation. It carries its own retry, five chances of its own, and a unit the engine keeps dropping stops the chapter from paying for it again.
- **The line a join carried reaches the series** (Studio › a series › glossary): a line read at a join is a line of the chapter like any other, so it is filed in the reading order where the join sits and it reaches the series' glossary with the rest.
- **A chapter held back by a join is in the unfinished lists** (Studio › a series, Studio › a chapter): both lists were built from pages, so a chapter whose only unfinished item was a join was not listed at all, and the number under the word "pages" counted a join as a page. Units sit in both lists now - one row per unit under its chapter, in the unit's own tint, named by the pair it sits between, and answered where it is with one call of its own or by accepting the join as it is - and the line above the list gives pages and joins as two numbers. A batch still runs pages, and a unit on a page he accepted leaves with the page.

### Changed

- **Arabic is drawn with more air between its lines** (the reader, Studio › the export): Arabic is set at 1.15 line spacing and every other language at 0.95, wherever a line is drawn - the reader's overlay and the export both go through the same fit, including the outline layout that has to break its lines exactly as the fill does. The fit itself is untouched; the spacing is the only difference.
- **A unit with no line finishes the chapter** (Studio › a chapter): a join whose crop has nothing legible in it is a unit with nothing to carry, not a failed page - the chapter finishes and is written, and the unit is listed as one that came back with nothing rather than as work still owed. A line of no letters at all builds no unit either, in a balloon or out, and a read that failed counts as no letters: a join whose crop came back as punctuation only is left on its page.
- **A boundary nothing could answer is said, not guessed** (Studio › a chapter): a join whose two pages were not both read in the run is reported in the chapter's own log line instead of being read as art, and a join answered once is not asked again in the same run.
- **An export says when a page came out at another size than its row** (Studio › the export): a page is written at its own size and a unit's line across the join is drawn inside that size, so a page that came out at another size is a line in the run's log naming both numbers.

### Fixed

- **Two letters one comic font draws wrongly, in English only** (every engine that translates a page through a language model): a question mark that comes back as a P, and a U drawn with a stem on the right that comes back as L or LI. Both are repaired in the part of the prompt that is the same for every series, and both are guarded so a page in another language, or the text a series description arrives in, is left alone.
- **A page whose unit never came back is not read a second time** (Studio › a chapter): a page that was asked and did not answer for its unit used to be read again from the start, which paid for the page twice and could not have answered for the unit either. It is an unfinished page of the chapter, and the run says which one.

## [0.9.7] - 2026-12-30

### Added

- **Several keys of his own, and one of them chosen** (Settings › Engines › Custom AI, the reader, Studio): his OpenAI-compatible servers used to be one address with one key. They are a list now - each entry keeps its own address, its own model and its own key, the number travels with the entry wherever it is drawn, and the entry the app translates with is his choice rather than a position in the list, so it is still his after a backup and a restore. A batch that moves to another entry for the rest of its own run folds that move into the same choice instead of writing a second one, and the entry he picked comes back when the batch ends.
- **The walk over his keys** (every engine of his own): when a key is the reason a page failed, the app moves through his order by his own rule - it starts at the key he chose, its first move is one step forward, and every move after that looks one step back first, because that is the key the run has already worked with, and goes two steps forward past it when that key may not be tried; both directions wrap around his order. A key at its request limit is out until the window the provider itself named passes and is available again after it, a key that refused or whose quota is spent is out for the rest of the run, a key that answered is available again, and the run stops when every key is out and reports what each one said. A page asks each of his keys at most once, whatever the clock does to a limit window - it used to be able to come back round to the key it started on - and a key he picks himself is always asked: a pick of his own starts the blocks over and drops the reader's memory of which key answered last, so the key he asks for is the key that is called.
- **The reader's next page starts at the key that answered** (the reader): a key that stopped answering was asked first on every page and cost a request each time. The entry that answered last is remembered for the session, so the pages after it go straight there, and it is dropped the moment he picks another key.
- **Continue batch** (Studio › a chapter): a chapter a stopped batch holds now carries the whole batch on from the chapter it stopped on, and says so - the button reads Continue batch rather than Continue - whether that chapter still has pages left or is already done. Review is offered only for a chapter with no batch behind it. A press that finds the batch no longer stopped says so plainly instead of doing nothing, and the card draws no button at all until it knows which of the two it is.

### Changed

- **A chapter he started by hand follows the same rule as a batch** (Studio › a chapter): three pages in a row at one of his own entries is the model, not the page - a hand-started chapter used to keep one model and stop on the third page, so the same chapter behaved one way inside a batch and another way on its own. It now moves to the next key under the same walk and asks the three pages again there, in their order, before it carries on past them. It moves without writing his selection: a hand run has no end-of-run restore behind it, so the key he chose stays his.
- **The Try line names the engine that answered, once** (Settings › Engines): the line under the Try box named the row he pressed rather than the engine that answered, so a call Custom AI answered read as the batches preference. It names the engine that answered, the key of it when the answer came from one of his own, that key's model and the time the call took - and the engine's name is not repeated in front of a key whose own name already begins with it.
- **The two notes say what the switch does** (Settings › Engines › Custom AI): the note on the order window and the note on the auto-switch row were written for a switch that owned the entry the reader translates with. The order note now says the automatic switch follows that order; the switch note says which failures move to another key in his order and translate the page again, and that a busy server or a lost connection does not switch keys. Both are his wording, in every language the app speaks.

### Removed

- **The note about a choice that is no longer locked** (Settings › Engines › Custom AI): the note that said the entry in use was the first one in his order described the old rule and was drawn nowhere. It is gone from every language.

## [0.9.6] - 2026-12-30

### Added

- **The automatic glossary keeps terms, not noise** (Studio › a series › glossary): the list the app built by itself used to keep rows that were never terms - a rendering that was the source string again, a rendering written in another script, the same term filed twice because two sources were translated the same way, and `Crow` standing beside `The Crow` as a second term. A term is now kept only when its rendering is a real translation in the series' own script, when the sources that share a rendering are one row and the row is the one the lines back more, and when the article in front of it is not part of it - `Crow` and `The Crow` are one term, and the row keeps whichever of the two the series writes more often. A term has to be said three times in the lines a build reads and to be said in a chapter - one chapter is enough, which is his call - rather than counted by mentions alone, because three mentions on one page are one page talking about something once. Names are kept as any other term - `King` and `Throne` are terms like any other - and there is no blocklist of ordinary words.
- **A term's row remembers the chapters it was counted in** (Studio › a series › glossary): the app wrote the translation a row holds, and the first build that read a different one replaced it, so one chapter's phrasing became the series' word. A row now keeps the chapters its reading was counted in, and a different rendering becomes the row's only after it comes back in four chapters the row has not counted yet - counted on the row, so it adds up across builds, and only the same rendering counts towards it. Four builds over one chapter are one chapter's phrasing read four times and move nothing, a build with no new chapter neither counts nor clears, and his own edit takes the row out of the counting for good. A row written before this change starts with no chapters behind it, so nothing is replaced on a count nobody measured.
- **The bar says when the chapter is being read** (the reader): a whole-page scan and a page that is off screen stopped prepare-ahead with a line in the phone log and left the bar saying whatever it last said, so a reader whose chapter was being read looked like one whose prepare-ahead was doing nothing. The bar has its own line for it now, in every language the app speaks, and it is said only while the page is on screen - a page he has left no longer claims a scan of a screen that is not in front of him.
- **A stopped prepare-ahead says why, and offers Check again** (the reader): prepare-ahead switched off in the settings and a metered connection wrote a log line and left the bar as it was, so those two looked the same as a reader where everything was working. Both say so on the bar now, and Check again is offered wherever prepare-ahead is stopped rather than in three of its five states - a check that never ran and a page that could not be prepared used to leave him a line and nothing to press.
- **A misread question mark is asked back** (every engine): a comic font can draw its question mark so close to a P that the on-device read takes the letter, and the reader gets a statement where the page asks a question. The prompt now asks the model to restore the question mark and drop the P when the sentence reads as a question, in the part of the prompt that is the same for every page and every series - measured on a model that answers for pages: without it a page's question came back as a statement, and with it the question mark was there while a name that ends in P was left alone.

### Changed

- **A verdict about a site is never filed from one second's failure** (the reader): a fetch that failed while the page's images were still arriving, an engine that could not translate the page image at all (a spent key, a rate limit, a timeout), and a blank read served from a cache with no text each wrote a permanent refusal against the site - so one rate-limited check, or a connection that blinked, was remembered as a site that cannot prepare ahead. They are named and filed nowhere now, and the line under the bar says what happened instead.
- **A page with no lettering is the page's answer, not a fault** (the reader): the full-width strip path counted the page's own silence - lettering gone at the strip's width, an engine that found no lines - as a failure of the check, so a page with no text filed nothing and the site was never judged at all. The cause decides now: a yield, a read that stopped and a cache-only read belong to this second, and the page's own silence belongs to the page.
- **A read with one window replayed from the cache is no measurement** (the reader): a mixed read - some windows from the cache, the rest fresh, and nothing readable between them - used to pass as a reading of the page and file a no-text verdict about the site. One cached window is enough to make the blank read no measurement, and the line says how many of the windows it was.
- **The image over the middle of the screen is the one that holds more of it** (the reader): the aim was decided by how far the middle of the screen sat inside each image, which for an image covering the middle is always nothing, so a narrow strip overlapping a page's tail was aimed at as though it were the page. The image holding the larger part of the visible page wins now, width included, and two of the same size go to the one whose own middle is nearer the screen's.
- **The pages ahead are planned again after a small scroll and after a scan** (the reader): the pages ahead were planned once, from the check, and never again - a scroll too small to capture moved the window they are counted from while the line kept describing the old one, and a whole-page scan left the bar as it was before it started. Both plan again now, and the scroll plans from the page image the last plan was made from and the scroll offset he is at.
- **The pages prepared ahead are dropped together with their mark** (the reader): the prepared pages are bounded by bytes and the oldest went in silence, leaving behind the mark that says a page is prepared - which is what stops it being paid for a second time - so the reader waited for bubbles that had already been thrown away. The mark and the record of the page's finished windows go with the page.
- **The check names the address it actually reached** (the reader): a fetch that followed a redirect reported the site's own address rather than the one that refused it, and a fetch that produced no image named no address at all. The address now travels with the fetch's own attempt, so a failure names where it was and not where it began.
- **A redirect keeps the headers the page's own request had, and the referer stops at the site's edge** (the reader): a hop to another host dropped the whole header block, not only the cookie, so a hotlink-protected CDN read the request as somebody else's and the page image was lost. The cookie is the one header that belongs to an origin; everything that describes the request travels with it. And the full chapter address used to travel as the referer to whatever host a redirect landed on, which put the page he was reading in a third party's log: the whole address is sent inside the site, the origin alone across sites, and the hop is named for what it is.
- **The batch's own entry is the one that answers** (Settings › Engines › Custom AI, Studio › a batch): a retry inside a page - a chunk the on-device engine translates on its own, a part asked again after a refusal - went back to the entry the app keeps for reading, so a batch that had moved to another entry lost the move for that part. A refused model's base form is asked of the page's own entry too, instead of another entry's addressing segment. And the auto-switch no longer locks the batch's own pick: the pick writes the batch's entry, inside a batch the ring walks nothing, so the switch was refusing him the one choice that still meant something.

### Fixed

- **Ignoring a page while the chapter is going no longer starts the chapter over** (Studio › a chapter, Studio › a series): accepting a page mid-run started a run of its own - the chapter's run was stopped at its next page boundary and the whole chapter began again, and the batch that had stood aside ran it a second time after the first had already written it, so a finished chapter was redone from page one instead of being exported. The run reads the accepted pages again before each page and before its ending is decided, so the page he accepted stops being a failed page and the run that was already going finishes and writes the chapter. A chapter that is not still going still gets the run that writes it.
- **A chapter a press wrote is not translated again by the batch waiting on it** (Studio › a batch): a press stands the running batch aside and runs the chapter that batch is still holding, and the waiting batch kept it as work to do - so when the room came back the drive found no chapter in the Studio, copied it in from the source again, and the chapter was translated a second time from page one after it was already in the library. The answer a save reaches is filed in the waiting batches too, so the chapter is done there and the drive carries on with the chapter behind it.
- **A chapter with no save folder picked no longer settles the batches waiting on it** (Studio › a batch): a save with no folder picked is done for the batch that made it, and filed that way in the batches waiting their turn it marked a chapter done that was never written into the library - the drive then moved past a chapter the library has not got. Only a chapter written into the library settles anything now.
- **A plan that stopped early says what stopped it** (the reader): the line under the bar was written as reading the chapter, and every early return after it left it saying that for the rest of the page - prepare-ahead off in the settings, a metered connection, a scroll that outran the plan. The line is a report of the last thing that happened, so it says which of those it was.

### Removed

- **The line for a wait that no longer exists** (the reader): a state named for a quiet wait that runs inside the check that already says it was drawn and could never appear. It and its line are gone from every language.
- **The locked note on the auto-switch** (Settings › Engines › Custom AI): the lock made sense while the switch owned the entry the reader translates with. The pick writes the batch's entry now and inside a batch the ladder decides, so the note that said the choice was locked goes, in every language.

## [0.9.5] - 2026-12-29

### Added

- **A batch moves between his own Custom AI entries instead of stopping over one** (Studio › a batch, Settings › Custom AI): three pages in a row that did not translate at the entry the batch is on used to stop the chapter and hold the chapters behind it, and one spent key stopped the whole queue. The batch now moves on his own order - the entry before the one that failed first, and then the first entry he has never tried at all - and asks the pages that failed again at the entry it moved to, in their order, before it carries on past them: a page is not a page that failed until it has failed at a model that answers for the pages around it. A spent key, a spent quota, a rate limit that outlived its waits and an overloaded provider move it the same way, from the page they land on, because each of them is that model's answer rather than the chapter's. A page that translates puts the batch back at the top of the ladder, a chapter he started by hand keeps the rule it had, a lost connection never moves it, and the run log keeps one line naming the entry it moved off and the one it moved to.
- **The engines list picks the entry a batch translates with** (Settings › Engines › Custom AI): picking one of his entries there used to write the key the reader translates with, and the entry a batch translates with was never written at all, so a batch always started at the head of his order however he arranged it. The pick now sets the batch's own entry, the tick follows that pick, the muted note under a row still names the entry the app would translate with, deleting an entry hands the batch's pick on to the one the confirmation names, and Custom AI's key sheet opens on the entry a batch uses.
- **A page can start translating the moment it opens** (Settings › Engines › Custom AI): one switch, off unless he turns it on, that starts every page as it is opened instead of waiting for the bar's Start.

### Changed

- **A bubble of one or two characters is never asked about** (the reader, the Studio, every engine): a page's punctuation, its page number and the noise the read pass finds were paid for as if they were lines, and a two-character answer cannot be a translation of anything. A bubble is asked only when it holds a letter and three characters, and the characters are counted without their spaces and marks. A sound effect is not a bubble and keeps its own floor of one character, because it is drawn lettering with its own rules and its own setting.
- **A site's prepare-ahead proof is filed under a zoom band, not a zoom** (the reader): a pinch inside the same band threw away a proof that had already passed, and the site was checked again for a page that had not changed. One answer now covers the band it was measured in, and the neighbouring bands keep their own.

### Fixed

- **A chapter no longer starts over** (Studio › a batch): the counter above the batch was the run's own page count rather than the chapter's, so a chapter of seventy-seven pages holding seventy-six read as "page 1 of 77" and every page of it was walked again behind a number that started at the top. The counter is the chapter's own progress now, and a chapter picked up again counts the pages it already holds.
- **A page that answers on the second ask keeps its chapter's pass** (Studio › a batch): one bad answer used to end the chapter there, send it back to the batch, and cost every page of it a second time. A failed page is asked once more inside the same pass, and only a page that fails both times is a page that failed.
- **A chapter waiting on a page says which page, and is not run again by itself** (Studio › a series): the row named the chapter and left him to find the page, and the batch queued the chapter again on its own. The problem row names the pages by number, the chapter's own badge says a page is missing, and the chapter waits for him instead of being paid for again.
- **A batch that stops leaves its record straight** (Studio › a batch): a stopped chapter that holds translated pages kept its working copy, a record that ended left the chapters it never reached marked as running, and a chapter was written as done before its copy was released. The record closes every chapter it never finished, and the done is written before the copy goes and shown after it.
- **Every shape asks the entry the page names** (Settings › Custom AI): the JSON contract passed the page's entry to the key ring and nothing else did - the pair contract, the numbered and plain turns and PLaMo each read the selection directly - so a batch that moved off an entry kept asking the one it left, page after page, in every shape but the JSON one.
- **Inside a batch the ladder is the only thing that switches** (Settings › Custom AI): with the key-switch on, the ring walked his keys under a page the batch had already named an entry for - the page was paid for at every key, the model that answered was invisible to the batch, and every page after it started again at the entry the batch had left. A batch's page is asked at one entry and one call, and the refusal goes back to the ladder that decides where the batch moves.
- **A page kept in the cache before the short-bubble rule is not served under it** (the reader, the Studio): the page was lettered from a cache written by a build that asked about bubbles this one leaves alone, so the same page came back different depending on which build made it.

### Under the hood

- **A push is compiled before it is trusted** (the build): a two-minute compile gate runs on the pushed commit itself, so a test that never compiled cannot be pushed first - it has already caught one.
- **The tests read the run log they wrote** (the build): the log is one buffer for the whole app, and a test that asserts nothing moved was reading the line the test before it wrote. Every test that reads it starts with it empty.

## [0.9.4] - 2026-12-29

### Added

- **The pages that did not finish, answered for the whole series at once** (Studio › a series): the bar above the chapter list counts the pages a run left unfinished across every chapter of the series - a page he accepted as it is is not one of them - and the count opens a list of them, grouped by chapter, each page with its number and its thumbnail and a tick. The two actions at the bottom of that list are about the pages he ticked and no others, while the bar's own two stay about every page: try them again, or accept them so their chapters finish and are written. Trying again goes through the batch, so it keeps going with the notification and the progress when he leaves the app, and it only touches the chapters that still hold an unfinished page: a page that worked is never paid for twice, a chapter with nothing unfinished is not queued at all, and a chapter whose selection finished while other pages did not is left unsaved rather than written half-translated. Everything is drawn disabled when there is nothing to act on, and the run log keeps a line for each press with the counts.
- **Saving a Custom AI key learns how to stop the model's thinking before the first page** (Settings › Custom AI): the walk that finds the degree a model stops thinking under ran inside the first translation, so that page paid for it. It is asked when the key is saved now, on a sample of its own, and a page's first call is one request with the degree already known. Nothing waits for it: the sheet closes as soon as the save lands, the walk carries on in the background after the screen is gone, and a walk that cannot be made writes nothing, so the page keeps its own ladder as the fallback. An answer is written only while the entry still has the address and the model it was asked about.

### Changed

- **A file no longer carries, or sets, anything that points the app's traffic somewhere** (Settings › Backup & restore): the engine, the batch engine, a Custom AI address or entry list, the key-switch, translate-on-open, the automatic glossary switch, request blocking and the two wifi-only answers stay on the phone that made the file, and a restore says which of them it left alone. A backup describes a phone; it does not get to redirect the next translation.
- **A glossary term a build did not find is kept and marked, not deleted**: one malformed reply, or one read over a window that moved, used to erase the term together with its pronoun and its count. The row now leaves the prompt until a build finds it again, and keeps everything it carried while it waits.
- **A gender correction needs the same answer twice**: the contradicting answer is stored with the count, so two builds saying SHE and then THEY is not two builds agreeing - a different answer starts the count again. A build over the same chapters no longer clears the count either.
- **A term's count is what the lines say, occurrence by occurrence**: a name said three times in one bubble counted as one line and was dropped, and a share rule measured in occurrences would have read an emphatic line as a word used everywhere - so the count is per occurrence and the share stays per line.
- **A gender is not taken from a name's new spelling** (Studio › a series › Build names & terms): when the series changed how it writes a name, the app's own row was written with whatever gender that one build answered, over the two-build rule, and an old dissent count was left chasing it. A changed rendering now follows the same rule as an unchanged one: one build records a dissent, two builds over a chapter nobody read before move the pronoun.
- **The opening chapter stays in the glossary request**: the lines are stored with the series' first chapter pinned, and the request that has to give something up dropped the oldest - exactly the pinned lines - so the newest lines answered about a cast they never introduced. The opening stays and the room that is left goes to the newest lines; the gender request reads them in the order the series wrote them.
- **A series' glossary counts what its chapters actually say** (Studio › a series › Build names & terms): how often a term was said is counted over the filed lines themselves, on both the original and the translated side, instead of being taken from the number the model wrote - a reply that overstated filled the glossary with words the series said twice. A term the lines do not back up is not written, and the ranking and the prevalence rule use the counted number.
- **A character's gender is asked for on a request that carries no translation** (Studio › a series › Build names & terms): the gender used to be answered in the same reply as the terms, with the app's own translation of each line in front of the model. It is now a second, small request over the original lines only, so the app's rendering can never come back as evidence about a character. It costs one more call per build, which is one per finished chapter.
- **A stored gender needs a second build to be overruled**: one contradicting answer is written down and counted, and the pronoun changes only when the next build agrees. A pronoun set by hand is still never touched.
- **The default translation notes are his own wording** (Settings › Languages & notes): the shipped default now names the target script it wants for Arabic, lists the dialect words it will not accept, fixes OCR slips only, takes a character's gender from the glossary and the context with masculine as the answer when neither says, and asks for a glossary rendering or a consistent transliteration of every name. A phone holding the previous default reads the new one instead of keeping the old wording, and his own notes are still his own.
- **In-app update checks default to this project's own releases** (Settings › About): a build made without a repository set asked the project this app grew out of for its updates, so it offered versions that are not this app's. The default is now this repository, and a fork's build still passes its own.

### Fixed

- **A site a file names does not start translating by itself** (Settings › Backup & restore): a restored site carried the file's auto-translate switch, so a page the file chose was translated on opening with this phone's key before anything on the screen said so. The switch is this phone's answer now: a new site from a file waits for his tap, and a site he already has keeps its own.
- **A name that ends in a particle's syllable is not cut in half**: the particle came off with the first match in the list rather than the longest, so 미나 became 미 - in the one path where there is no glossary to put the name back. The longest particle goes first, a cut is only made when what is left is still a name, and two stacked particles (진우에서는) come off together.
- **One malformed reply no longer empties the glossary**: a reply that named nothing marked every automatic term uncertain, which took the whole glossary out of the prompt until a chapter finished. Such a reply marks nothing, one build marks at most half of the rows, and the table is bounded - the rows no build has found go first once a series is over its ceiling.
- **A Korean name keeps its particle out of the bubble, and an Arabic one keeps its preposition out of the count**: the particle Korean glues onto a name is stripped before a name the glossary does not hold is transliterated, so 진우가 is جينو and not جينوغا; Arabic's و/ال/ب/ل and its possessives no longer hide a name the glossary holds; and a bubble that is only a name the series knows is lettered from the glossary instead of being dropped for having no Arabic in it.
- **A restore leaves this phone's privacy answers alone** (Settings › Backup & restore): a file used to turn on sending page images to the provider, and to hand the reader the hosts it named to navigate to by itself. Both are answers about this phone and this person's pages, so a restore now leaves them as they are and says so beside the settings it could not use.
- **A file can no longer name this phone's Custom AI servers at all** (Settings › Backup & restore): an entry's address is where the next translation's pages go, and the key typed for it is filed under the entry's id, so the list is now left out of the file on the way out and refused on the way in. A file that still names one - an older build's, or one written by hand - does not write that list: the phone keeps its own entries, their locks and their keys, and the restore names the list as one it left alone. The rest of a file is still restored as before, and a restore never touches a stored key.
- **A series' automatic glossary reads the chapters it is on now** (Studio › a series › Build names & terms): the build read the series' oldest filed lines, so past one call's worth of them it was asked about the first chapters for ever, and a character who first appeared later never entered the glossary however often she came back. It now reads the opening chapter - the cast as the series introduced it - and the newest lines, so what the series says now is what its glossary keeps up with.
- **A Korean name is matched as a word, and written in the reader's own letters** (the reader, the Studio, every prompt): Hangul is written with spaces between its words, so a Korean term is matched as a whole word; only Japanese, which writes without spaces, is looked for inside a longer run. A Hangul name a model leaves in an Arabic line is written in Arabic letters (진우 becomes جينو) instead of a Latin romanisation inside an Arabic bubble.
- **A term is matched the way a name is actually written** (the reader, the Studio, and every prompt): a page writing `JIN-WOO` or `Jin-Woo,` carried none of the glossary that named him, because the term was looked for character for character, and a Korean name was never matched at all when its particle was glued on (`진우는`). Case, punctuation, spacing and a particle after the name no longer hide a term, and two spellings of one name are one row rather than two renderings of the same character.
- **A name left in the source's own writing system is written, not lost** (every engine): a Korean name the model left in Hangul inside an Arabic line made the line unusable, so the region stayed as it was drawn and the sentence went with it. The series' glossary now answers for the names it holds, and a Hangul name it does not hold is transliterated, so the line is lettered.
- **A gender read off one chapter can be corrected by a later one** (Studio › a series › names & terms): a character's pronoun was decided once and never revisited, so a wrong reading of the first chapters stood for the whole series. A chapter finished since the last build re-examines it, and a pronoun he set by hand is still never changed: editing a row makes it his, and the app stops writing over it.
- **A batch that retries the pages that failed starts them instead of failing the row** (Studio › a series): the guard on a page set refused every set that came with a batch, and the failed-pages path is exactly that - the batch hands the pages it is retrying to the run as a set - so every retry fell over before a page was translated and the row ended FAILED. A set asked with redo is still refused, because a redo clears the chapter's translated stage for every page.
- **A private window leaves no dump, no URL in the log, and renders on its own profile** (the reader): the prepare-ahead dump wrote a screenshot, the fetched bytes, the URL and the page's own text to disk with no window guard, the bar's log line carried the full URL, and the offscreen renderer drew on the app's ordinary profile - the session a private window exists to keep apart. Every write path asks one flag now, closing it drops the folder handle and what the last fetch left in memory, and the renderer adopts the window's own profile before the view reports a setting.

### Under the hood

- **The database is at schema 15**: a glossary term keeps the count of the builds that disagreed about a character's pronoun and the value they disagreed with, and a term the series' lines no longer back up is marked uncertain rather than deleted. Every step up to it is a migration, so a phone keeps what it already has.
- **A run that failed while fetching its dependencies is retried instead of reported as a failure** (the build): the retry read the log through a pipe that could die of SIGPIPE, so it said "no fetch" about a log whose first line was a 429, and a log it could not read at all was reported as a commit that failed. It reads the whole log now, names more of the ways a fetch fails, and says so when it cannot read one.

## [0.9.3] - 2026-12-28

### Added

- **A series' own terms have a screen, and a build that fills them** (Studio › a series): the glossary the engines are told opens from the series itself, with the terms he wrote and the ones the app found, the automatic ones marked, and a rendering the app read differently offered on his row and taken with one press. The build button under it asks the engine now instead of waiting for the third translated chapter, and the line under the two buttons says what it answered.
- **A series builds its own glossary from the chapters it has translated** (Studio › a series › Build names & terms): once a series has three translated chapters, the app reads back the pairs it made - the original line and the translation it settled on - and asks the engine once to name the people, places, organisations, titles and abilities that keep coming back, three times or more, with the rendering the translations used. The terms go into that series' own glossary marked automatic, where they are listed, edited and deleted like any other, and a term he wrote himself is never replaced: when the engine reads it differently, the other rendering is offered on his row instead. Nothing is written twice, the build runs again only when the series has gained a translated chapter, and the run log keeps a line for each build with its counts. Each finished chapter files its lines as it ends, before its working copy is deleted, so a chapter that has been written out can still teach the next one what it called everyone.
- **How much of the page before it an engine reads is yours to set** (Settings › Languages & notes › Context lines): the two lines a prompt carried were a fixed number, and they are now a choice from 0 to 10 - five unless you change it - on every route: the JSON contract, the numbered and plain fallbacks, the on-device prompt and its per-bubble retry, and PreferredAI's PLaMo Translate. 0 sends no context block at all. The number travels in the backup, and changing it redraws a page rather than serving what the old setting produced.
- **Every route is told what the page is and which terms must not be renamed** (Settings › Custom AI): the glossary terms a page actually says and the two lines before it now reach the shapes that were asked without them - the numbered and the plain fallback, and the on-device per-bubble retry - and PreferredAI's PLaMo Translate takes both in its own request fields, `chat_template_kwargs.context` and `glossary` as a list of `{source, target}` for the page's terms only, since it refuses the system message that would otherwise carry them. An empty block is left out rather than sent empty, and a term the server would refuse the whole page over is dropped instead of failing it.
- **The shape a page is asked in can be locked** (Settings › Custom AI): the switch beside the shape pins the one the sheet shows, so the app stops choosing for the entry - no shape picked from the model's name, and no move to another shape when one comes back refused. A page the locked shape could not carry says the shape is locked and can be opened, instead of being asked another way behind your back. Unlocking gives the question back to the app.
- **The header a key travels in can be locked** (Settings › Custom AI): the switch beside the key header pins the header the sheet shows, so the key is sent in it and no other - the server is not asked which header it takes, and a refusal is reported with the lock named rather than the key being quietly moved to another header. A locked header stays through a new key, a new model and a new address; unlocking hands the question back to the server.
- **A route for PreferredAI's PLaMo Translate models** (Settings › Custom AI): `plamo-3.0-translate` and `plamo-3.0-translate-trial` are translation engines behind a chat endpoint - they refuse any system message and refuse a request without a target language - so they are asked in their own shape: one user turn holding the page's lines separated by newlines, the language pair in the request's `chat_template_kwargs` with the plain codes (`ar`, not `ar-EG`), and no system message and no tools. The reply's lines go back to their bubbles in order, a reply with a different number of lines fails the page rather than shifting a line into the wrong bubble, and the shape is read from the model's own id, so nothing has to be set. The sheet's Test asks these models the way a page does, instead of reporting a working key as refused for answering the wrong question.
- **The pages that did not finish, answered for the whole series at once** (Studio › a series): the bar above the chapter list counts the pages a run left unfinished across every chapter of the series - a page he accepted as it is is not one of them - and the count opens a list of them, grouped by chapter, each page with its number and its thumbnail and a tick. The actions at the bottom of that list are about the pages he ticked and no others - try them again, accept them, or try the ticked ones and accept the rest - while the bar's own two stay about every page: try them all again, or accept them all so their chapters finish and are written. A press there runs at once rather than after the batch: the batch stops at its next page boundary and stands aside, the press runs with the batch's own folder and answers, and the batch is carried on as soon as it ends. A page's picture opens that page, and coming back leaves the list open with the same pages ticked and the list where he left it. A page that has failed again since a retry says so under its number. Trying again goes through the batch, so it keeps going with the notification and the progress when he leaves the app, and it only touches the chapters that still hold an unfinished page: a page that worked is never paid for twice, a chapter with nothing unfinished is not queued at all, and a chapter whose selection finished while other pages did not is left unsaved rather than written half-translated. Everything is drawn disabled when there is nothing to act on, and the run log keeps a line for each press with the counts.
- **Token usage is recorded for the built-in Gemini engine** (Settings › Token usage): a Gemini call wrote no row at all, for two separate reasons - the native reply reports its counts under `usageMetadata`, not `usage`, and the request body carries no model id because the id sits in the path. Both are read now, and the thoughts a reply spent are counted inside its output and named beside it, since the screen adds input and output alone.
- **The model list offers only models that translate** (Settings › Custom AI, Gemini): an image model, a transcription model and a classifier all answer the same endpoint, and none of their ids says what they make, so they are no longer offered - picking one failed every page it was asked for.
- **The recommended order holds the models a free key actually answered with**: `gemini-3.1-flash-lite`, the fastest of them, in Modern Standard Arabic and with no thinking, and `gemini-3-flash-preview` are in it, and no 2.5 id is left. A model the key's own list no longer holds is skipped rather than recommended.

### Changed

- **The default translation notes ask for plain Modern Standard Arabic** rather than a dialect, and a phone that stored a text this app wrote as a default before is moved to the new one on the next read - the earlier defaults as a set and not the latest alone, so a phone that never opened the setting is moved too. A note he wrote himself, including one he emptied, is kept exactly as it is.

### Fixed

- **A chapter finished by a retried page is written to the save folder**: a page retried from the chapter screen ran the chapter as a run of its own, which the batch never saw - the run ended finished and nothing wrote the chapter, while the same chapter accepted with Ignore was written. The retry now runs inside the batch, with the folder and the gate's answers, and the pages already translated are not paid for twice.
- **A page of one-word lines is left as drawn**: a page whose every line was one word, with no spaces - a page of shouts and sound effects - was refused by the guard when the model would not translate it, so the shape ladder was walked and the page failed, which in a batch also counted against the chapter and could stop the run. Such a page is answered with an empty result instead: every bubble stays as the page drew it and the run carries on. A single word is still sent like any other bubble, and a page holding a real line behaves exactly as before.
- **A retired Gemini model is named instead of swapped**: a model id the key's list no longer holds used to be replaced by the default without a word, and the list now says so.
- **A stop reason is named instead of read as a bad reply**: a reply stopped for LANGUAGE, MALFORMED_FUNCTION_CALL, IMAGE_SAFETY, UNEXPECTED_TOOL_CALL or TOO_MANY_TOOL_CALLS says which one it was, instead of reaching him as "invalid reply" after a repair that could not work. A reason the app has never seen is still left to the contract.
- **A refusal says what the server said**: a request the provider turned down shows the sentence it sent with it - "HTTP 400: target_lang is required" - instead of the bare status code, and a refusal that names its reason only as `detail` keeps that sentence too. The code alone named nothing to fix.

## [0.9.2] - 2026-12-26

### Added

- **A way out of a chapter that stopped over a page the engine could not translate** (Studio, batch): the sheet says how many pages failed and offers to save the chapter with those pages left as they are, and the failed page itself carries Retry and Ignore, so a chapter with one bad page is no longer held out of the save folder with nothing to press.

### Changed

- **Carry on the batch carries on a chapter that failed**: the action used to put back only the chapters a cancel had left, so a batch stopped over a bad page came back to the same page count and the same "done" with nothing running; a chapter that failed is now named in the carry-on and is run again.

### Fixed

- **A chapter with one bad page is no longer left out of the save folder**: a run that ended over a page it could not translate ended failed, and only a finished run was written, so the sheet could count every page as done while the chapter itself was never written anywhere.
- **A new entry can fetch its model list before it is saved**: Refresh list and Test appear as soon as a key and an address are there, instead of only after a model id was typed and the entry saved, and the list is read with the header the server takes even though the entry has taught nothing yet.
- **A key the server refuses is no longer reported as a missing one**: a 401 or a 403 on a saved key says the server refused the key, and names the header it was refused in, instead of telling you to add a key you already have; and when another header answers, the sheet takes it and asks again rather than leaving the entry failing.
- **The test line carries the server's own answer**: a refused test shows the status the server gave and the message it sent, under the sheet's own sentence, so the reason is read from the server rather than guessed at.
- **The key sheet holds together at a large type size**: SAVE keeps its own width instead of being squeezed into a sliver, and the three key headers are a list rather than chips that could wrap the third one out of sight.

## [0.9.1] - 2026-12-26

### Added

- **The key header is learned from the server, and yours to change** (Settings › Custom AI): the app asks the entry's own model list with `Authorization: Bearer`, then `x-api-key`, then Azure OpenAI's `api-key`, moving on only when the server answers 401 or 403 and never sending two headers in one request. What the server took is kept on the entry and used by every call - the translation, the plain call, the route prefix, the model list and the test - and the sheet shows it, with the three to choose from if you know your gateway better. A header you pick is used as it stands, and the question goes back to the server only when the key or the address changes. Anthropic's own address is untouched.

### Changed

- **The model list and the test sit under the model they act on**: the count of models the key offers and Refresh list, then Test and its line, now come directly under the model field, above the notes that describe how the request is shaped.

## [0.9.0] - 2026-12-26

### Added

- **A list of Custom AI servers** (Settings › Custom AI): each entry keeps its own address, model and key, and can be added, reordered and deleted. Each one has a test call, so a key and a model are proven before a chapter uses them.
- **A key that is refused hands the page on**: a rate limit or a refused key moves the page to the next entry in your order, and only a failure about the key itself hands over, so one bad key no longer costs the page.
- **Claude and Gemini as rows**: Claude is its own engine on `/v1/messages`, with its own headers and model list, and Gemini's OpenAI-compatible layer is a preset, so a Gemini key can sit in your list and take part in the ordering.
- **A per-minute call budget** (Settings › Studio), off unless you turn it on. A wait on it says it is waiting on your own limit rather than on a stalled engine.
- **Thinking, judged by the reply**: a Custom AI entry is asked for no reasoning in the shape its own documentation gives, once per entry, and what the server answers decides whether that mechanism is kept. A model that refuses it is remembered, and the sheet says which answer it has.
- **Token usage** (Settings › Token usage): the period's total first, then one line per model with its input, output and total, over ten periods from 10 minutes to All. Hide takes a model out of the list without changing the total. Only what a provider reports is recorded; nothing is estimated, and a local engine writes nothing.
- **Fonts on demand**: a catalogue of 34 Arabic families, each pinned to one commit of Google's fonts with its size and SHA-256. Tajawal and Lalezar ship inside the app; the other 32 download from the picker, whose rows show the state, the size, a retry and a delete.
- **A preview for every family**: a family that is not on the phone still draws its own sample line in the picker, from a subset carrying only that sentence. A preview can never letter a page: the catalogue cannot name one as a lettering file, the lettering check refuses an entry without one, and a font whose only file is a preview is lettered in the fallback.
- **Settings › Storage › Fonts**: every font byte the app keeps - the families you downloaded, the fonts you added, and the leftovers of a download that never finished - each with its size and a delete.
- **A restore that asks about fonts**: a pick this phone cannot draw is cleared to Auto rather than lettered in a face you did not choose, and offered back in Settings › Backup, one row per kind of text, with a download for a catalogue family and Ignore for the rest. A font you added on the other phone says to add it again.
- **A page you accept as it is** (Studio) carries a small mark on the written image and no longer holds its chapter out of the library.
- **A page has a ceiling on the requests it may make**: 28 on a Custom AI server, and a page that reaches it fails as that page rather than stopping the batch.

### Changed

- **A saved page keeps its own size.** A chapter the Studio saves or exports is composed a band at a time and written at the page's full resolution, so a long strip is no longer written at the size it was read at. The reader still reads at the page size limit and draws what it read.
- **Every engine is asked in the shape its own documentation gives**, once, and only that shape; a refusal says which part of the request stopped it.
- **The reply budget follows the text**, so a long page gets room for its own answer and a translation asks for no thinking.
- **The marker between the lines is `(##)`**, the one that survived both models, and a marker a model rewrote is not the marker that was sent.
- **Resume carries on at the stop the scan gave up at**, not at the top of the page.
- **A setting too long for this version** is refused and named rather than cut in half, a number outside the range its setting allows comes back at the edge of that range, and the per-minute limit travels in a backup like every other setting.
- **The model list reads as a list**: narrower rows, smaller names, more space between them, and the totals grouped.

### Fixed

- **A small scroll in the reader** is translated instead of being ignored, the viewport is captured 300 ms sooner after you stop, and coming back to a viewport already translated is served from the patch cache instead of being translated again.
- **A fling in the reader** no longer redraws and rescales every bubble on screen once per frame: the patches stay where they sit on the page and the layer moves with the scroll.
- **A bubble is drawn the moment its own text lands**, in groups of four on the on-device engine, instead of the whole reply being awaited before anything appears.
- **The page prepared below the screen** is drawn when you scroll to it instead of being translated a second time, and preparing ahead gives up after eight seconds when a page never finishes loading.
- **A popup the reader refuses** no longer keeps its throwaway window, a page image is capped at 32 MB with a deadline, and the wait for images still loading ends when nothing on screen is left untranslated.
- **Opening a Mihon folder** no longer closes the app on an archive that declares more entries than the cap allows, and a chapter saved into Mihon's local library has its series and chapter names sanitised.
- **A chapter written again over a folder this tool made** stages its new pages and swaps them in, so a failure leaves the chapter that was there whole; a chapter deleted while a batch runs ends that chapter's run instead of leaving the queue waiting on it.
- **A cancelled description call stops the save** instead of being swallowed, the series description is translated once and read from the description itself, and the pages you accepted go with the chapter you accepted them in.
- **A font file that is not a font** cannot letter a page and does not stop the app: the family answers that it cannot letter, the page is drawn in the fallback, and the family is remembered as broken instead of throwing on every draw.
- **A family whose download fails** says so and offers the download again, a delete that cannot finish names the family it could not remove, and the picker's rows stay one height so no row is cut in half above the footer.
- **A release date on an Arabic phone** is read in the digits that phone writes, and numbers stay Western throughout the app on a phone whose own digits are not.
- **Arabic and Russian counts** read right at every number, the scrollbar sits on the left in an Arabic interface, and the warning that this phone's library is the only copy is in every app language.
- **A batch that cannot reach its save folder** tells you to pick the folder again and try that chapter, in Arabic as in English, instead of telling you to carry on without it.

## [0.8.14] - 2026-12-17

### Added

- **Browsing data** (Settings › Storage): a row that clears what the reader's WebView kept for the pages you read - cookies, site storage, the HTTP cache, saved form entries and the HTTP auth replies - and says whether all of it went or the phone kept some. It asks first, because clearing the cookies signs you out of every site open inside the app, and it runs the wipe the private window already runs when it closes, over the app's own store; the translated pages cache has its own row and is not touched.
- **Mihon folder** (Studio): pick your Mihon folder once and see every series it holds and, inside a series, its chapters in reading order with their numbers, titles and page counts, read from `ComicInfo.xml` first and the folder name after it. The folder is remembered between visits, the screen can forget it, and the grant it keeps is read-only, so nothing in your Mihon folder is ever changed.
- **A pause every few pages** (Settings › Studio): the batch's breather now comes every few pages as well as lasting a set time, so 5 pages and 1 second is one pause instead of five, and it never falls after a chapter's last page.

### Fixed

- **A small scroll in the reader** is translated instead of being ignored until something bigger moved, and the viewport is captured 300 ms sooner after you stop: the settle was 450 ms and a scroll under a fifth of the screen counted as no movement at all. Neither costs an engine call, because the bubbles already lettered are skipped.
- **Coming back to a viewport already translated** is served from the patch cache instead of being translated again. The cache key hashed the whole snapshot, the patches the app itself had drawn included, so one viewport hashed differently on every capture and never matched. What the app draws over the page is now left out of the key; what the page draws is still hashed in full.
- **A fling in the reader** no longer redraws and rescales every bubble on screen once per frame: the patches are drawn where they sit on the page and the layer is moved by the scroll offset, so a scroll step moves the layer and draws nothing.
- **The wait for images still loading** after a viewport was translated ends as soon as nothing on screen is left untranslated, and after 30 seconds instead of three minutes.
- **The page prepared below the screen** is now drawn when you scroll to it instead of being translated a second time: the queue stored its work under the hash of the whole page image while the screen asked for the hash of the viewport snapshot, so the two never met and every prepared page was written to disk and never shown. Its patches are now kept in memory and placed on their art as it comes into view, at any zoom, and left off the parts a floating control of the page's own covers. The queue also stops while the page you are reading is being translated, and for three seconds after a scroll, so it no longer takes the OCR the page on screen is waiting on.
- **A capture no longer waits three seconds on images it has already read**: the wait is 600 ms and is only taken when an image on screen has nothing lettered over it yet, and the rest of a page still loading is added when it lands. Two whole-document walks per settled viewport are gone with it - the settle's re-anchor now uses the map the capture reads anyway, and the chapter's page list is read once and kept instead of after every translation.
- **The first bubbles arrive sooner on the on-device engine**: the page's bubbles are translated in groups of four and each group is drawn as it comes back, instead of the whole engine reply being awaited before anything appears. Paid engines keep their single call per page, so nothing costs more.
- **The spinner in the reader** starts when the capture starts instead of after it, and a cloud engine that stalls now gives up after 25 seconds instead of 50, so the bar offers its fix instead of spinning: the HTTP read timeout under it was 60 seconds, which the old cap sat inside.
- **A popup the reader refuses** no longer keeps its throwaway window: the probe every `window.open` and `target=_blank` link gets was told to destroy itself through a queue that only runs once a view is attached to a window, which that probe never is, so each popup kept a WebView, the reader's client and its patch bitmaps for the life of the app.
- **Preparing the next page ahead** gives up after eight seconds when the page never finishes loading, instead of holding a second WebView, a Presentation and a VirtualDisplay until you leave the reader.
- **A page image in the Studio** is no longer drawn from a tile the tile cache has just recycled on another thread, which closed the app when a zoom or a page change landed while the page was being drawn.
- **A page image in the reader** is capped at 32 MB and its fetch now gives up after 30 seconds: the address comes from the page itself, so a site - or an ad that swapped itself in - could otherwise stream gigabytes into memory, or drip a byte at a time with no deadline at all.
- **Opening a Mihon folder** no longer closes the app on an archive that declares more entries than the cap allows: the count is read from the archive's own index, Zip64 included, before that index is built, and an archive that still runs out of memory becomes one chapter with no page count while the rest of the series lists.
- **Saving a chapter into Mihon's local library** sanitises the series and chapter names it writes, as an export already did: a `ComicInfo` series like "Fate/stay night" makes one folder the next run finds again, instead of a nested path it can never list or a batch that fails.
- **Choosing a cover** decodes each candidate at the size it is shown at instead of reading the whole picture first, so a very large cover or first page no longer takes the app down while the sheet opens.
- **A release date on an Arabic phone** is read in the digits that phone writes (`٢٠٢٤-٠٥-٠١`, or with its own separator between the parts) instead of being refused with Save greyed out and no reason given, and the digits a chapter's `ComicInfo.xml` brings in are written back as Western ones, so an exported chapter keeps its Year, Month and Day.
- **Numbers stay Western** on a phone whose digits are not: the model's size and its download percentage, the language-pack count, a batch's cost estimate, the reader's count of the parts of a page it could not translate, the zoom chip in the Studio and a PDF's page names no longer turn into Arabic-Indic digits while the rest of the app is Western.
- **The warning that the library on this phone is the only copy** is now in all fifteen app languages instead of English and Arabic alone, and so is the page count in the Mihon folder's list.
- **Arabic and Russian counts** read right at every number: three items or three days no longer take the singular form in Arabic, and Russian no longer says "3 объектов".
- **The scrollbar** sits on the left in an Arabic interface, where every other bar on the phone is, instead of on the right.
- **A batch that cannot reach its save folder** tells you to pick the folder again and try that chapter, in Arabic as in English, instead of telling you to carry on without it.
- **A Custom AI key that fails mid-page** no longer costs the page: the same request is attempted again with the next key in your order, and only a failure that is about the key itself hands over, so one bad day cannot spend every key you saved.
- **Every Custom AI key failing** used to show nothing at all in the reader's error row, because that row had no case for it. It now shows the per-key list with the on-device engine as the way out.
- **An engine row's name and its subtitle** each stay on one line, ending in an ellipsis rather than splitting a name over two lines ("Custom" over "AI") or a model id mid-token ("gpt-4.1-mi" over "ni").
- **A font picker's rows** are sized by the height a row really draws, so the list no longer cuts its last row in half.
- **Font downloads follow the Wi-Fi-only switch**, as every other download does, and a pick that cannot be lettered resolves to Auto instead of leaving the page unlettered.
- **A server address in an Arabic key sheet** shows in full: it is drawn left to right like the model id beside it, instead of scrolling to its end and showing "tps://api.openai.com/v1" with the leading h outside the field.
- **A test's duration in an Arabic sheet** reads "1.2 s" instead of "s 1.2".

### Changed

- **Deleting a saved site asks first** (Sites): Delete sits in the same row as Save and takes the site's glossary, its notes and its remembered answers with it, so it now says what goes and that it cannot be undone, and nothing is deleted until the question is answered.
- **Putting a batch away asks first** when it still holds chapters only its record can bring back, and the question's **Carry on the batch** now carries the batch on instead of only closing the question.
- **A chapter the batch is translating** is listed in the export as being translated and cannot be ticked, instead of the whole export being refused because one chapter was busy.
- **Cancel on a Studio run's notification** opens the question instead of stopping the run, so a mis-tap on the notification cannot end a batch that was half done.
- **Settings › Storage now counts the reader's browsing data.** The cookies, site storage, HTTP cache and saved forms the pages you read leave on the phone are measured on that page and in the figure at the top, instead of taking up space no number there admitted to.

## [0.7.0] - 2026-11-23

### Added

- **Translate whole page** (reader ⋮): the app scrolls a vertical reader from the top to the bottom by itself and translates every screen, with 30% overlap so no bubble is cut in two, then returns you to where you were; every translation stays while you read the page. Engines that cost quota or time (a key, or on the device) ask first how many screens it will be. **Cancel scan** stops it and scrolls back; touching the page stops it where you are. Contributed by @marufmoinuddin (#29).
- **Backup & restore** (Settings, between Appearance & language and About & updates): saves your sites, each series' glossary and notes, and your translation notes to a file you choose, and restores them on another phone or after a reinstall. A restore shows what the file holds and waits for your OK; it adds to what you have (a site at the same address, or a term of the same series, is updated) and never deletes anything. Backups never hold API keys, other settings, downloaded models or Studio files.
- **Cancel in Settings › Try a translation.** A try that hangs can be cancelled, and a cloud engine's try now stops by itself after 45 seconds as "took too long". Saving a new model or key stops a running try and clears its old result, so Translate runs the text again with what you saved.

### Changed

- The README was rewritten: features, engines, the Studio, getting started and an FAQ, with the screenshots of the reader and the Studio.
- **Gemini asks for the least thinking each model allows.** A bubble needs no reasoning, so each request starts at the lowest level the model's family accepts (a token budget for 2.5, MINIMAL for Gemini 3 Flash and Flash-Lite, LOW for the Pro models, 3.7 and later and Gemini 4) and steps down only if the model refuses it. `temperature` is no longer sent to Gemini 4 and 3.6 and later, which ignore it. Models whose saved settings came from the old rules are tried once more with the new ones.
- **The model list puts the best choices first.** In the Gemini key sheet, the models suited to translating bubbles (the Flash and Flash-Lite ones your key can use) come first; every other model is still there.
- **Clearer failures** in Settings and the reader: too slow, no secure connection, and a model your key cannot use each get their own message instead of "network error" or "unavailable". A 403 that is not about the key (a project that needs verification or billing) shows Google's reason instead of asking for a key you already have.

### Fixed

- Whole-page scan: the text of the menu item, the dialog and the progress is now translated into every app language (it showed English).
- Whole-page scan: a page that scrolls inside an element, not as a whole, is now noticed after the first step, instead of the same screen being captured again at every stop.
- Whole-page scan: when a lazy page loaded more at the bottom, the scan jumped to the new end and skipped what had loaded in between; it now goes on step by step.
- Whole-page scan: a scan started right after another was cancelled no longer collides with its scroll back, and a scan running when the page's language is detected starts again in that language instead of stopping without a word. The menu item waits until the reader is ready.

## [0.6.0] - 2026-11-15

### Added

- **Notifications are asked for at the first open** (Android 13+), so the first-start downloads and Studio runs show their progress. Asked once; no storage permission is asked for or needed (the Studio uses the system pickers).
- A finished download the system saved under another name (`model-1.part`) is now found and kept; leftover numbered copies are deleted.
- **First-open setup.** After the notification question, the app lists what it still needs (manga-ocr ~140 MB, LaMa ~208 MB on phones with 4 GB of RAM or more, the Japanese, Korean and Chinese language packs) with the total size, and asks Wi-Fi only (the default) or Wi-Fi or mobile data. Nothing downloads before that answer; Later asks again at the next open. A model you delete afterwards is not downloaded again.
- **Download over Wi-Fi only** (Settings › Models & downloads, on by default): every model and language-pack download waits for Wi-Fi unless it is turned off. Changing it applies to downloads already waiting too: those that have received nothing are queued again under the new choice, ML Kit's language packs included. A model row says "waiting for Wi-Fi" while it is held back.
- **Default export folder.** Settings › Studio › Default folder can now be changed: Downloads (`Download/Panelglass`) or any folder you pick. Every manga without a folder of its own exports there; the export screen's folder choice offers "Default: <folder>" beside picking one for the manga.
- **Thirty Custom AI keys, in your order.** The Custom AI engine keeps up to thirty of your own keys, each with its own server address, model and key. The list is named by position (Custom AI 1, Custom AI 2, and so on) and the order is the one you arrange, in its own sheet with a move on every row; it never rearranges itself. What the app translates with is marked above the list: with auto-switch off you pick it and a failure changes nothing, and with auto-switch on a key that is refused or whose quota is spent hands over to the next key in your order and the same page is translated again. Busy servers, dropped connections, a model the server no longer offers and a reply that cannot be read never switch a key, and when every key has failed the error names each one with its own reason instead of showing one sentence. Deleting a key asks first and names the key that takes over. An older version's single Custom AI server and key become the first entry once, at the next start.
- **A model list for every Custom AI key.** Each entry's sheet asks its own server for the models it offers (`GET {baseUrl}/models`), remembers the answer so the sheet opens on it, and refreshes on the button. A server that fails, refuses the key or has no list leaves the field free text with one line saying why, and saving never waits for the list.
- **A test button in a Custom AI key sheet.** One small request through that entry's own address, with the key as it stands in the field even if it is not saved yet: it answers "Works, in 1.2 s" or the reason it failed, in the same words the key-switching error uses. It saves nothing, switches nothing, and says that it spends a request and a few tokens.
- **Gemini among the Custom AI providers**, so a Gemini key can live in your own list and get the order and the auto-switch. It uses Google's OpenAI-compatible endpoint (`https://generativelanguage.googleapis.com/v1beta/openai`), which serves both the chat calls and the model list. The dedicated Gemini row is unchanged.
- **Custom AI providers.** The Custom AI key sheet offers DeepSeek, Grok, GPT, Claude, Gemini and OpenRouter by name: picking one fills in its address (locked), and **Custom** takes any other. Settings › Engine & keys shows the provider with the model ("DeepSeek · deepseek-chat"). Nothing new is stored: the provider is read from the saved address.
- **Custom AI**, a translation engine for your own OpenAI-compatible server. Name its address and the model in Settings and paste your key: the app sends a plain text Chat Completions request to `<your address>/chat/completions` and reads the text on the device, so no image ever leaves the phone. The address must be HTTPS; a pasted `…/chat/completions` address is accepted and no `/v1` is added for you. Replies from home servers are read tolerantly (a bare object, a fenced or wrapped array, text parts), a malformed reply is retried in one self-contained request that asks only for the bubbles the reply missed or garbled (the good ones are kept, so a bad reply never costs the whole page twice), and the key sheet warns when the model name gives away a model of about a billion parameters or less (saving is still allowed).
- **Privacy policy and licences in the app**: Settings › About & updates › Privacy and Licences open the [privacy policy](PRIVACY.md) and the [licences](LICENSES.md) that shipped with your version, readable offline, with a link to the same page on GitHub. The policy now also says what Google's ML Kit libraries report to Google (diagnostics such as the device model and app version; never your text or pages).

### Changed

- **Settings, redesigned**: one long page became a hub with search and eight pages: Engine & keys, Languages, notes & sound effects, Models & downloads, Sites, Studio, Storage, Appearance & language, About & updates. Each hub row says what its page holds now; on a tablet or a wide window the page opens beside the hub.
  - **Engine & keys** lists every engine as a choice, the free ones on the phone first; the chosen cloud engine shows its model (and Custom AI its address), and the Try box sits next to it.
  - **Languages**: a button swaps From and To, recent language pairs are one tap away, translation notes are edited in place with Reset to default, and the glossary count is shown.
  - **Storage** shows what Panelglass takes and what is free; **Sites** can clear the translated pages cache, update the block lists now, and set the language Translate page uses.
  - **About** links to the release notes, the source code, a new issue, the licences and the privacy notes.
- The Settings page for the reader is now called **Sites**, and the Sites and Studio rows use the same icons as the bottom tabs.

### Fixed

- Pressing **Update** on the block lists while they were already updating said "Update failed"; it now waits for that update and shows its result.
- The storage bar on Models & downloads now follows a model being downloaded or deleted, instead of keeping the old total.
- Picking From and then To in quick succession no longer undoes one of the two, and no longer adds the in-between pair to the recent pairs.
- When the default export folder is gone (its permission taken back, its SD card removed), the export screen offers `Download/Panelglass` for that manga instead of only the missing folder.
- Switches in the Paper & Ink theme have a white knob, so the dark track no longer hides them.

### Security

- Model downloads refuse cleartext addresses, and the update client refuses cleartext requests and redirects.
- Translation engines no longer follow redirects (a redirect would re-send the page text, and for Gemini the key, to another host), refuse plain HTTP on every hop, and stop reading a reply past 4 MB.
- Changing the Custom AI address to another server while keeping the saved key now asks first: keep the key for the new server, or enter a new one.

## [0.5.0] - 2026-11-08

### Changed

- The free on-device engine is now named **Google Translate (ML Kit)** in the engine picker, Settings, the reader and the Studio, so it is not mistaken for the Google Translate app or its cloud service. It works exactly as before.
- **README demo and screenshots**: the reader recording, its preview, the before/after captures and every Studio
  screenshot now show the openly licensed webcomic [Pepper&amp;Carrot](https://www.peppercarrot.com) by David Revoy
  (CC BY 4.0, Japanese translation by guruguru) instead of commercial manga, with its credit in the README and NOTICE.
  The old captures, and a screenshot of a third-party reading site, are removed.

### Added

- **More comic archives import into the Studio**: `.zip`, `.cb7` and `.7z` beside `.cbz`, told apart by their contents rather than their name (a 7z named `.cbz` opens too). Archives made by Mihon, other readers and archivers that the Studio used to call damaged or empty now open: pages stored uncompressed with their sizes after the data, Zip64 and Deflate64 archives, and file names in Japanese or Chinese encodings. Pages are recognised by their image data, so pages without an extension or named `.jfif` come in, as do AVIF files most encoders write. An archive holding chapter archives (a `.zip` of `.cbz` files) imports as one chapter each, and a pack of several series (a reader app's download folder zipped whole) offers **One manga per series**: each series becomes its own manga, titled from its ComicInfo.xml or its folder, and a manga already in the Studio with the same title gets that series' chapters.
- **Exports show up properly in Mihon** and other local-folder readers: every export now writes the manga's `cover.jpg` (the Studio's cover, or the first page) and a series `ComicInfo.xml` into its folder, so Mihon's local source shows the cover, and the publication status reaches Mihon (Mihon's own ComicInfo field, also in each chapter) instead of "Unknown". Importing a chapter Mihon downloaded picks its status and summary up too, and an alternative title travels both ways as ComicInfo's `LocalizedSeries`
- The import now lists what it left out and why: images in a format it can't read (HEIC, JPEG XL, BMP, TIFF), entries packed with an unsupported compression method, and archives nested two levels deep. RAR (`.cbr`) and password-protected archives get their own message instead of "damaged".

## [0.4.0] - 2026-10-31

### Added

- **Export clean pages** from the Studio: a new step in Export asks *Translated* (the lettered pages, as before) or *Clean* (text-free pages: the bubbles' text and replaced sound effects erased, nothing lettered), for lettering elsewhere. Clean chapters are named `… (Clean)`, so they never replace a translated export.
- **Studio translation in the background**: a chapter keeps translating when you leave the app or turn the screen off, with a progress notification (Pause, Resume, Cancel; tap it to open the chapter). It waits on its own while the phone is too hot, in Battery Saver or below 15% without a charger, while Gemini has no network, or while the reader is using the on-device model, and carries on afterwards. If Android stops it, it picks up where it left off the next time you open the app, and an interrupted **Translate again** is finished rather than forgotten. **Settings › Models › Studio runs only while charging** (off by default) holds on-device runs until you plug in. Android 13+ asks once to allow the notification.

## [0.3.0] - 2026-10-29

### Added

- **Glossary & pronouns** in the reader (⋮): character names and terms per series, each character with a pronoun (he, she, they), plus notes for the series. Gemini and the on-device models use them; Google Translate uses the names and terms.
- **Translation notes** in Settings: instructions for the AI engines on every series (tone, honorifics, how to treat missing subjects). They start with suggested notes for English (casual dialogue, honorifics kept, no invented pronouns, short lines); edit them, or empty them to send none.
- **Sound effects** setting: Keep or Replace (the default) the original effects in the reader.
- **A second text detector** (PP-OCRv6, bundled, 1.8 MB) finds sound effects and other text the comic detector missed; with Replace, effects nothing can read are still erased.
- **In-app updates**: a newer release is offered once a day (Update or Later), downloaded in the background, checked against its published checksum and handed to Android's installer. **Settings › About** checks on demand, and *Check automatically* turns the daily check off.
- More Japanese and Korean sound effects in the built-in dictionary. Hiragana and katakana spellings of an effect both match, and so does a spelling with an extra or missing ッ or ー (ガツーン, ガツンッ → ガツン).

### Changed

- The reader switches to the page's own language (Japanese, Korean or Chinese) when it differs from Settings, unless the site has its own.
- Text that reads as nothing is read again in high contrast, which finds narration on dark art and outlined lettering.
- Editing a glossary or notes translates pages again instead of showing cached ones.

### Fixed

- Choosing **Auto** as the reader's font now sticks for someone who had picked a font before the font catalogue.
- A translation provider's reply that is not JSON (a Wi-Fi login page in its place) now shows as an unusable reply, like any other, instead of a generic error.
- TalkBack names every switch in Settings and the Studio's panels (it read "Switch, off" with no name), and the whole row now turns the switch on or off.

## [0.2.0] - 2026-10-02

### Added

- **Studio**, a new tab that translates chapters you already have into image files:
  - **Import** images, a PDF or a `.cbz`. ComicInfo.xml fills in the details, and a CBZ with a folder per chapter becomes several chapters. Manga get covers, details and a searchable library.
  - **Translate** a whole chapter with the engine chosen in Settings; stop and **Continue** at any time.
  - **Review** bubble by bubble: correct the original or the translation, re-translate, add missed text, mark false detections *Not text* or delete them, and mark pages reviewed. Zoom up to 8×; undo and redo every step.
  - **Clean and restyle**: the original text is removed and the translation lettered inside each balloon's traced shape. Set font, size, colour, outline, fill, border and rounded corners per bubble or page; reshape bubbles and brush out leftovers. Optional **LaMa** cleanup (208 MB) rebuilds artwork under text.
  - **Sound effects**: keep or replace, with presets, and move, turn, stretch or bend them.
  - **Fonts**: 21 bundled fonts with a default for every target language, plus your own `.ttf` / `.otf` / `.ttc`.
  - **Export** a chapter or a whole manga as images, CBZ or ZIP (with ComicInfo.xml) to Download/Panelglass or a folder you pick.
- **Reader fonts**: Settings › Fonts offers every Studio font and your own. **Auto**, the new default, picks a comic font made for the target language.
- **Tablets and Chromebooks**: a navigation rail and side-by-side layouts on wide windows, and keyboard shortcuts in the editor.
- **Settings › Storage** lists each Studio manga's size and deletes it.

### Changed

- **Google Translate is the default engine** on a new install. If you use Qwen and never picked an engine, you stay on Qwen.
- **Language packs download only when needed**: Japanese, Korean and Chinese at first start; any other when you tap **Download** or pick it in Settings › Models.
- Panelglass now needs **Android 12** or later.
- **https only**: `http://` addresses and links open as `https://`; a site that only serves http no longer loads.
- Links opened from another app are no longer translated automatically; tap **Start**.
- Translations stay on the page while you zoom.
- Moving to a new phone no longer copies Panelglass's data.

### Fixed

- Changing the reader font now redraws pages translated earlier.
- A very large block list can no longer exhaust memory, and a damaged cache file is discarded safely.
- A web page can no longer impersonate Panelglass's in-page helper, and an oversized reply from a page is ignored.
- Pop-up windows are checked without running their scripts or reading local files.

## [0.1.0] - 2026-09-27

The first release. Panelglass is a manga translator for Android: open a raw manga, manhwa, manhua or webtoon site,
press **Start**, and every speech balloon, caption and sound effect is erased and redrawn in your language, right
where it was. It needs Android 8.0 or later.

### Added

- **Screen translation in the reader.**
  - Press **Start** and the screen is translated. After each scroll, the next screen is translated once the page settles.
  - Translations stay pinned to the artwork while you scroll or the site shifts its layout.
  - Scrolling and paged readers both work: a tap or swipe page turn is noticed, pages still downloading are picked up when they arrive, and rotating the phone translates the new layout.
  - Balloons cut off at the screen edge wait until they are fully on screen.
  - Only comic art is translated, never the site's toolbars floating above it.
  - **⋮ → Re-translate** reads the current screen again from scratch.
- **In-place lettering.**
  - The original text is removed and the translation is fitted into the same balloon or caption box, sized to stay readable.
  - Vertical Japanese is supported.
  - Three lettering fonts are included.
- **Four translation engines, cloud or fully offline:**
  - **Gemini**, with your own API key: it reads each balloon itself for the best quality and speed, and works with any Gemini or Gemma model your key can use.
  - **Google Translate**: on-device (ML Kit), free, with ~30 MB offline language packs.
  - **Qwen 2.5 1.5B**: an on-device model, a one-time 1.6 GB download. It runs on the GPU, or on the CPU on phones under 6 GB of RAM; **Settings → Models → Qwen runs on** changes it.
  - **Gemma 4 E2B**: a higher-quality on-device model, a 2.6 GB download for phones with 8 GB of RAM.
- **Built for comics.**
  - A bundled comic text and bubble detector finds the lettering.
  - Japanese is read by the optional manga-ocr model (140 MB download) or by ML Kit.
  - Model downloads keep going in the background and resume after interruptions. Every file is checked against a pinned SHA-256.
- **Languages.**
  - Translate from Japanese, Korean, Chinese (Simplified and Traditional), English, Spanish, French, German, Italian, Portuguese, Russian, Indonesian or Vietnamese.
  - Translate into any of those, or into Thai, Arabic or Hindi.
- **Your sites.**
  - No sites ship with the app: add the readers you use and pin favourites.
  - Set languages, auto-translate and ad blocking per site.
  - Recent chapters are kept in History.
- **Ad and pop-up blocking.**
  - Public block lists (AdGuard DNS, HaGeZi pop-up ads, StevenBlack as a fallback) are fetched and refreshed daily.
  - Pop-ups and popunders are caught, and interstitials and tap-hijacking overlays are cleaned up.
- **Translate page** (**⋮ → Translate page**): translates the site's own text, such as titles, chapter lists and comments, on the device. **Show original** puts the page back.
- **Try a translation** box in Settings, to check an engine before reading.
- **Themes and app language.**
  - Four themes: Default, Panel Pop, Soft Bloom, and Paper & Ink.
  - The interface is available in 16 languages (Arabic right to left), switched in **Settings → App language**.
- **Privacy.**
  - API keys are encrypted with the Android Keystore and never logged.
  - The offline engines keep everything on the device, and there is no Panelglass server.
  - Nothing is backed up, and uninstalling removes everything.
