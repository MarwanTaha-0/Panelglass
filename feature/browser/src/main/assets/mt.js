// Panelglass in-page bridge. Injected at onPageStarted; start() runs at onPageFinished.
// Surface (keep it this small):
//   app → JS : __mt.start()              one cosmetic pass hiding full-screen interstitials
//   app → JS : __mt.viewportMap()        {images:[{x,y,w,h,k}], overlays:[{x,y,w,h}], pending:n} in CSS px, viewport-relative
//                                        (k: the image's URL, so a patch can stay on its image when the layout moves):
//                                        where comic pixels are, and which controls float above them (fixed/sticky
//                                        ones, and drawn elements a reader lays on top of the art)
// Screen translation draws its patches natively over the WebView; nothing is written into the page.
(function () {
  if (window.__mt) return;
  var started = false;
  // Layers hidden as interstitials, with what it takes to put each one back.
  var hiddenLayers = [];
  // Taken before the page's own scripts run (document-start injection), so a page cannot swap the serialiser.
  var stringify = JSON.stringify;

  // Popunders and redirect ads live on window.open; comic sites need neither.
  // Locked, so a script cannot put it back; a new window that still gets through (target=_blank, a fresh iframe's
  // own open) is decided natively (NewWindows).
  try {
    Object.defineProperty(window, 'open', { value: function () { return null; }, writable: false, configurable: false });
  } catch (e) { try { window.open = function () { return null; }; } catch (e2) {} }

  // Every image and canvas the app can see, including those in a frame of the same site.
  //
  // A reader that lays its chapter inside a frame draws the art in that frame's own document, and a walk of the top
  // document alone finds nothing there: prepare-ahead then had no image to name on every site that does it. A frame of
  // another origin cannot be read from here at all (the browser forbids it), so those are still invisible; a frame of
  // this site is read exactly as the top document is.
  function allMedia() {
    var out = [], seen = [];
    function collect(doc) {
      for (var i = 0; i < seen.length; i++) if (seen[i] === doc) return;
      seen.push(doc);
      var found = doc.querySelectorAll('img,canvas');
      for (var k = 0; k < found.length; k++) out.push(found[k]);
      var frames = doc.querySelectorAll('iframe');
      for (var f = 0; f < frames.length; f++) {
        var inner = null;
        try { inner = frames[f].contentDocument; } catch (e) { inner = null; }
        if (inner) collect(inner);
      }
    }
    collect(document);
    return out;
  }

  // Whether el holds the comic itself: a large image or canvas of its own (not one inside an ad iframe). A reader
  // that shows its pages in a full-screen fixed layer must never be hidden as an "overlay".
  function holdsArt(el, vw, vh) {
    var media = el.querySelectorAll('img,canvas');
    for (var i = 0; i < media.length; i++) {
      var m = media[i];
      var r = m.getBoundingClientRect();
      if (r.width * r.height > vw * vh * 0.2) return true;
      // A page image that has not loaded yet has no size: the layer is not judged as an overlay until it does.
      if (m.tagName === 'IMG' && !(m.complete && m.naturalWidth > 0)) return true;
    }
    return false;
  }

  // The things he is meant to press, inside a layer that would otherwise be hidden.
  var PRESSABLE = 'button,input,select,textarea,a[href],[onclick],[role="button"]';

  // Whether el holds something he can press: such a layer is his, not an interstitial. A pressable that covers the
  // layer itself is the ad's own click target, not a control inside it, and does not count.
  function pressable(el, area) {
    var found = el.querySelectorAll(PRESSABLE);
    for (var i = 0; i < found.length; i++) {
      var f = found[i];
      if (f === el) continue;
      var cs = window.getComputedStyle(f);
      if (cs.display === 'none' || cs.visibility === 'hidden') continue;
      var fr = f.getBoundingClientRect();
      if (fr.width === 0 || fr.height === 0) continue;
      if (fr.width * fr.height >= area * 0.6) continue;
      return true;
    }
    return false;
  }

  // Gives back a layer hidden as an interstitial that has since grown something he has to press.
  function giveBackPressed() {
    for (var i = hiddenLayers.length - 1; i >= 0; i--) {
      var h = hiddenLayers[i];
      if (!h.el.isConnected) { hiddenLayers.splice(i, 1); continue; }
      // Nothing inside a hidden layer has a size, so it is shown for the length of this check with visibility off:
      // the measurement is real, and the task has not yielded, so nothing is painted before it is hidden again.
      var vis = h.el.style.getPropertyValue('visibility'), visPri = h.el.style.getPropertyPriority('visibility');
      h.el.style.setProperty('visibility', 'hidden', 'important');
      h.el.style.removeProperty('display');
      var pressed = pressable(h.el, h.area);
      if (pressed) { if (h.display) h.el.style.setProperty('display', h.display, h.priority); }
      else h.el.style.setProperty('display', 'none', 'important');
      if (vis) h.el.style.setProperty('visibility', vis, visPri); else h.el.style.removeProperty('visibility');
      if (pressed) hiddenLayers.splice(i, 1);
    }
  }

  // Whether node landed inside a layer that is hidden: the only thing that can turn one back into something he uses.
  function touchesHidden(node) {
    for (var i = 0; i < hiddenLayers.length; i++) if (hiddenLayers[i].el.contains(node)) return true;
    return false;
  }

  function transparent(cs) {
    return !cs.backgroundColor || cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent' ||
      parseFloat(cs.opacity) < 0.05;
  }

  // Cosmetic pass for fixed-position layers over most of the viewport:
  //   interstitials (an ad iframe, or a high z-index box that is not the comic), and
  //   tap-catchers (an empty, invisible layer whose only job is to send the first tap to an ad).
  // Hiding one also lifts the scroll lock such layers put on the page. A layer with something he can press inside it
  // is his (a menu, a dialog, a settings sheet), not one of these.
  // roots: the elements to look at (with their descendants); the whole body when omitted.
  function hideOverlays(roots) {
    var hid = false;
    try {
      var all = [];
      if (!roots) all = document.body ? document.body.getElementsByTagName('*') : [];
      else roots.forEach(function (n) {
        if (n.nodeType !== 1) return;
        all.push(n);
        var d = n.getElementsByTagName('*');
        for (var j = 0; j < d.length; j++) all.push(d[j]);
      });
      var vw = window.innerWidth, vh = window.innerHeight;
      for (var i = 0; i < all.length; i++) {
        var el = all[i];
        var cs = window.getComputedStyle(el);
        if (cs.position !== 'fixed' || cs.display === 'none') continue;
        var r = el.getBoundingClientRect();
        if (r.width * r.height < vw * vh * 0.6) continue;
        if (holdsArt(el, vw, vh)) continue;
        var z = parseInt(cs.zIndex, 10) || 0;
        var isAd = el.tagName === 'IFRAME' || el.getElementsByTagName('iframe').length > 0;
        var empty = (el.textContent || '').trim().length === 0 && !el.querySelector('img,svg,canvas,video,input,button');
        var catcher = z > 0 && transparent(cs) && empty;
        // Something he can press inside it: his layer, not the page's interstitial. It is left alone, and given back
        // if the page draws such a thing into it later (giveBackPressed).
        if ((isAd || z > 1000 || catcher) && !pressable(el, r.width * r.height)) {
          hiddenLayers.push({ el: el, area: r.width * r.height,
            display: el.style.getPropertyValue('display'), priority: el.style.getPropertyPriority('display') });
          el.style.setProperty('display', 'none', 'important');
          hid = true;
        }
      }
      if (hid) {
        [document.documentElement, document.body].forEach(function (n) {
          if (n && window.getComputedStyle(n).overflowY === 'hidden') n.style.setProperty('overflow', 'auto', 'important');
        });
      }
    } catch (e) {}
  }

  // Interstitials often arrive seconds after load: for the first minute, look at what gets added to the page (only
  // that, batched per 500 ms, at most 40 passes) so a long chapter is not rescanned on every change. The watch stays
  // on while a layer is hidden, and a layer that grows something he can press is given back however late that is.
  function watchOverlays() {
    if (!window.MutationObserver || !document.body) return;
    var added = [], passes = 0, open = true, queued = false, grown = false;
    function pass() {
      queued = false;
      if (grown) { grown = false; giveBackPressed(); }
      if (open && added.length) {
        var batch = added.slice(); added.length = 0;
        hideOverlays(batch);
        if (++passes >= 40) open = false;
      }
      if (!open && hiddenLayers.length === 0) mo.disconnect();
    }
    var mo = new MutationObserver(function (records) {
      for (var i = 0; i < records.length; i++) {
        var nodes = records[i].addedNodes;
        for (var j = 0; j < nodes.length; j++) {
          if (nodes[j].nodeType !== 1) continue;
          added.push(nodes[j]);
          if (touchesHidden(nodes[j])) grown = true;
        }
      }
      if (queued || (added.length === 0 && !grown)) return;
      queued = true;
      setTimeout(pass, 500);
    });
    mo.observe(document.body, { childList: true, subtree: true });
    setTimeout(function () { open = false; if (hiddenLayers.length === 0) mo.disconnect(); }, 60000);
  }

  // Read-only and frozen: a page script cannot replace the bridge or its methods to feed the app its own answers.
  Object.defineProperty(window, '__mt', { writable: false, configurable: false, enumerable: false, value: Object.freeze({
    // The overlay pass, and nothing else: [hideLayers] is the switch that says whether this page's own layers may be
    // hidden at all. Off, the page keeps every layer it drew, which is the point of turning the switch off when a site
    // breaks - it used to keep hiding them, and the only way to stop it was to turn ad blocking off entirely.
    start: function (hideLayers) {
      if (hideLayers === false) return;
      if (started) return; started = true;
      hideOverlays();
      watchOverlays();
    },
    // Every page image in the chapter, in document order, so the app can prepare the ones below the screen before he
    // scrolls to them. Same key as viewportMap uses (the image's URL, a canvas: its place among canvases), and the same
    // test for what counts as art: a large image or canvas of the reader's own, not an ad's.
    chapterPages: function () {
      var out = [], canvases = 0, media = allMedia();
      for (var i = 0; i < media.length; i++) {
        var el = media[i];
        if (el.tagName === 'CANVAS') canvases++;
        var r = el.getBoundingClientRect();
        // The same size test viewportMap uses, so a page prepared here is a page the map can name.
        if (r.width < 96 || r.height < 96) continue;
        var k = el.tagName === 'IMG' ? (el.currentSrc || el.src || '') : 'canvas#' + (canvases - 1);
        if (!k) continue;
        out.push(k.length > 512 ? k.slice(0, 128) + '#' + k.length + '#' + k.slice(-256) : k);
      }
      return out;
    },
    // Why chapterPages found nothing, when it found nothing: every candidate it saw with its sizes and the reason it
    // was turned down, and how many frames or shadow roots it could not look into at all. A gate that says "no images"
    // without this leaves the cause to guesswork.
    chapterPagesVerbose: function () {
      var out = { seen: 0, pages: 0, rejected: [], frames: 0, crossOrigin: 0, shadow: 0 };
      var media = allMedia();
      out.seen = media.length;
      for (var i = 0; i < media.length; i++) {
        var el = media[i], r = el.getBoundingClientRect();
        var k = el.tagName === 'IMG' ? (el.currentSrc || el.src || '') : 'canvas';
        var why = null;
        if (r.width < 96 || r.height < 96) why = 'under-96';
        else if (!k) why = 'no-key';
        if (!why) { out.pages++; continue; }
        if (out.rejected.length < 10) {
          out.rejected.push({
            tag: el.tagName, src: (k || '').slice(0, 120),
            nw: el.naturalWidth || 0, nh: el.naturalHeight || 0,
            w: Math.round(r.width), h: Math.round(r.height), why: why
          });
        }
      }
      var frames = document.querySelectorAll('iframe');
      out.frames = frames.length;
      for (var f = 0; f < frames.length; f++) {
        var inner = null;
        try { inner = frames[f].contentDocument; } catch (e) { inner = null; }
        if (!inner) out.crossOrigin++;
      }
      var all = document.querySelectorAll('*'), shadows = 0;
      for (var s2 = 0; s2 < all.length && s2 < 4000; s2++) { if (all[s2].shadowRoot) shadows++; }
      out.shadow = shadows;
      // Zero candidates has more than one cause, and two of them leave no trace in the list above: art drawn as a CSS
      // background, and a reader that has not hydrated yet. These three lines separate them on the first report.
      var imgs = document.querySelectorAll('img'), canv = document.querySelectorAll('canvas');
      out.imgTotal = imgs.length;
      out.canvasTotal = canv.length;
      out.readyState = document.readyState;
      out.incomplete = 0;
      for (var q = 0; q < imgs.length; q++) { if (!(imgs[q].complete && imgs[q].naturalWidth > 0)) out.incomplete++; }
      var bgs = 0, bgsSrc = [], scanLimit = Math.min(all.length, 2000);
      for (var b = 0; b < scanLimit; b++) {
        var el2 = all[b], bi = null;
        try { bi = window.getComputedStyle(el2).backgroundImage; } catch (e) { bi = null; }
        if (!bi || bi.indexOf('url(') < 0) continue;
        var rr = el2.getBoundingClientRect();
        if (rr.width < 96 || rr.height < 96) continue;
        bgs++;
        if (bgsSrc.length < 3) bgsSrc.push(bi.slice(0, 120));
      }
      out.backgrounds = bgs;
      out.backgroundSrcs = bgsSrc;
      return out;
    },
    // How many page images on screen are still downloading, the one number a wait for them needs. The same test
    // viewportMap counts `pending` with, over the images alone: waiting used to walk the whole document for it.
    // The page's own natural sizes for the images it holds, so a report can put the DOM's size beside the fetch's: a
    // strip fetched at 225 px wide and drawn by the page at 900 is a fact about the request, not about the site.
    imageSizes: function () {
      var out = [], media = allMedia();
      for (var i = 0; i < media.length && out.length < 80; i++) {
        var el = media[i];
        var k = el.tagName === 'IMG' ? (el.currentSrc || el.src || '') : 'canvas';
        var r = el.getBoundingClientRect();
        out.push({
          src: (k || '').slice(0, 160), tag: el.tagName,
          nw: el.naturalWidth || 0, nh: el.naturalHeight || 0,
          w: Math.round(r.width), h: Math.round(r.height)
        });
      }
      return JSON.stringify(out);
    },
    pendingCount: function () {
      var vv = window.visualViewport;
      var ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
      var vw = vv ? vv.width : window.innerWidth, vh = vv ? vv.height : window.innerHeight;
      var media = document.querySelectorAll('img'), n = 0;
      try {
        for (var i = 0; i < media.length; i++) {
          var el = media[i];
          var r = el.getBoundingClientRect();
          if (!(r.width > 0 && r.height > 0 && r.right > ox && r.bottom > oy && r.left < ox + vw && r.top < oy + vh)) continue;
          if (r.width < 96 || r.height < 96) continue;
          if (!(el.complete && el.naturalWidth > 0)) n++;
        }
      } catch (e) {}
      return n;
    },
    // The parts of the viewport that are page images, and the DOM controls floating over them.
    // Nothing outside an image rect is comic art, and nothing under an overlay rect is either.
    // Rects are relative to what is on screen, the visual viewport: getBoundingClientRect is relative to the layout
    // viewport, which a pinch zoom leaves behind (zoomed in, the layout viewport stays at 0,0 while the part shown
    // and the WebView's scroll offset move). Unzoomed the two are the same.
    viewportMap: function () {
      var vv = window.visualViewport;
      var ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
      var vw = vv ? vv.width : window.innerWidth, vh = vv ? vv.height : window.innerHeight;
      var images = [], nearby = [], overlays = [], artEls = [], pending = 0;
      function rect(r, key) {
        var o = { x: Math.round(r.left - ox), y: Math.round(r.top - oy), w: Math.round(r.width), h: Math.round(r.height) };
        if (key) o.k = key;
        return o;
      }
      // What a page image is, whatever the layout does around it: its URL (a canvas: its place among canvases).
      // A data: URL can be megabytes, and the app caps the reply: a long one is kept as its ends and its length.
      function keyOf(el, n) {
        var k = el.tagName === 'IMG' ? (el.currentSrc || el.src || '') : 'canvas#' + n;
        return k.length > 512 ? k.slice(0, 128) + '#' + k.length + '#' + k.slice(-256) : k;
      }
      // r: a layout-viewport rect (getBoundingClientRect).
      function visible(r) {
        return r.width > 0 && r.height > 0 && r.right > ox && r.bottom > oy && r.left < ox + vw && r.top < oy + vh;
      }
      function overArt(r) {
        var left = r.left - ox, right = r.right - ox, top = r.top - oy, bottom = r.bottom - oy;
        for (var a = 0; a < images.length; a++) {
          var q = images[a];
          if (left < q.x + q.w && right > q.x && top < q.y + q.h && bottom > q.y) return true;
        }
        return false;
      }
      function holdsPage(el) {
        for (var a = 0; a < artEls.length; a++) if (el === artEls[a] || el.contains(artEls[a])) return true;
        return false;
      }
      // Watermark text (a reader ID printed across the art) is see-through: it is not a control.
      function faint(cs) {
        var m = /rgba\([^)]*,\s*([\d.]+)\)/.exec(cs.color || '');
        return parseFloat(cs.opacity) < 0.5 || (!!m && parseFloat(m[1]) < 0.5);
      }
      function ownText(el) {
        for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3 && n.nodeValue.trim().length > 0) return true;
        return false;
      }
      // Whether el is what the user sees at its own centre, i.e. it is drawn on top of the art there. The point is
      // clamped to the part on screen; elementFromPoint takes layout-viewport coordinates, like r.
      function onTop(el, r) {
        var x = Math.min(ox + vw - 1, Math.max(ox, r.left + r.width / 2)), y = Math.min(oy + vh - 1, Math.max(oy, r.top + r.height / 2));
        var hit = document.elementFromPoint(x, y);
        return !!hit && (hit === el || el.contains(hit));
      }
      try {
        var media = allMedia(), canvasN = 0;
        for (var i = 0; i < media.length; i++) {
          var r = media[i].getBoundingClientRect();
          var key = keyOf(media[i], media[i].tagName === 'CANVAS' ? canvasN++ : 0);
          if (visible(r) && r.width >= 96 && r.height >= 96) {
            images.push(rect(r, key)); artEls.push(media[i]);
            // A page still downloading is painted partly or not at all: capturing it reads half a caption.
            if (media[i].tagName === 'IMG' && !(media[i].complete && media[i].naturalWidth > 0)) pending++;
          } else if (r.width >= 96 && r.height >= 96 && r.right > ox && r.left < ox + vw &&
                     r.bottom > oy - vh && r.top < oy + 3 * vh) {
            nearby.push(rect(r, key));
          }
        }
        // Controls floating over the art are small and drawn; full-size fixed wrappers (ad slots, drawers,
        // transparent containers) are neither and must not blank the page.
        var all = document.body ? document.body.getElementsByTagName('*') : [];
        for (var k = 0; k < all.length; k++) {
          var el = all[k];
          // The rect first: an element that is not on screen cannot be an overlay, and its style is not asked for.
          // getComputedStyle is the expensive read here, and a chapter's DOM is mostly below the fold; the answer is
          // the same either way, because both tests only ever drop an element.
          var er = el.getBoundingClientRect();
          if (!visible(er) || er.width * er.height > vw * vh * 0.35) continue;
          var cs = window.getComputedStyle(el);
          var pinned = cs.position === 'fixed' || cs.position === 'sticky';
          // A reader drawn in a full-screen fixed layer lays its bars over the page with absolute positioning, so
          // a drawn element on top of the art counts too, whatever its position (it is never the art itself).
          if (!pinned && (images.length === 0 || cs.position === 'static')) {
            if (images.length === 0 || !ownText(el)) continue;
          }
          if (cs.visibility === 'hidden' || cs.display === 'none' || parseFloat(cs.opacity) === 0) continue;
          if (pinned) {
            var drawn = !transparent(cs) || el.querySelector('img,svg,canvas,button,input') || (el.textContent || '').trim().length > 0;
            if (drawn) overlays.push(rect(er));
          } else if (overArt(er) && !holdsPage(el) && (!transparent(cs) || (ownText(el) && !faint(cs))) && onTop(el, er)) {
            overlays.push(rect(er));
          }
        }
      } catch (e) {}
      return stringify({ images: images, nearby: nearby, overlays: overlays, pending: pending });
    }
  }) });
})();
