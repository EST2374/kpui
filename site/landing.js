// The start page's movement: the island's film and the sky it gives the page, parts that come in
// as one scrolls to them, the views that light up, the code's tabs and the copy buttons.
// Without it, or where the reader asked for less motion, the page is the same page standing still.
(function () {
  'use strict';
  var calm = matchMedia('(prefers-reduced-motion: reduce)');
  var all = function (selector) { return Array.prototype.slice.call(document.querySelectorAll(selector)); };

  // ---- The island -------------------------------------------------------------------------
  // The film's seconds and the minute of the day at each, as SiteIsland.kt filmed them.
  var DAY = [[0, 1190], [2.5, 1240], [7, 1500], [9, 1730], [11.5, 1825], [14, 2000], [17, 2500], [20, 2630]];
  // The sky's colours at a minute, up high and at the horizon: the table in Isle's own IsleSky.kt.
  var SKY = [
    [0, 0x080d20, 0x1b2747], [290, 0x0d1430, 0x2a3358], [345, 0x2a3c73, 0xb9746e], [395, 0x4679b0, 0xf4b58a],
    [480, 0x3f86c6, 0xf0dcbc], [720, 0x2b79c2, 0xbfe0ef], [1000, 0x3c80bd, 0xe9dcc0], [1110, 0x46659f, 0xf6a86e],
    [1165, 0x343f78, 0xe27658], [1220, 0x171e45, 0x553f6b], [1300, 0x0a1026, 0x1f2b4e], [1440, 0x080d20, 0x1b2747],
  ];

  var BRIGHTEST = 78;

  function between(table, at) {
    var i = 1;
    while (i < table.length - 1 && table[i][0] < at) i++;
    return { from: table[i - 1], to: table[i], part: (at - table[i - 1][0]) / (table[i][0] - table[i - 1][0]) };
  }
  // The colour between two, no brighter than the page's grey text can be read on: the sky of noon
  // would light a section so much that it could not.
  function mix(a, b, t) {
    var rgb = [16, 8, 0].map(function (s) { return (a >> s & 255) * (1 - t) + (b >> s & 255) * t; });
    var bright = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2];
    var part = Math.min(1, BRIGHTEST / bright);
    return 'rgb(' + rgb.map(function (c) { return Math.round(c * part); }).join(' ') + ')';
  }

  var film = document.getElementById('island');
  var slider = document.getElementById('day');
  var hour = document.getElementById('hour');
  var button = document.getElementById('play');
  var root = document.documentElement;
  // Whether the reader wants it to run, and whether it is in the window: out of it nothing is played.
  var wanted = !calm.matches;
  var visible = true;

  // The sky's colours light the sections below, so they are worked out only once those are to be
  // seen: with every change the browser paints all of that light again.
  function light() {
    var minute = minuteNow();
    var s = between(SKY, minute);
    root.style.setProperty('--sky-top', mix(s.from[1], s.to[1], s.part));
    root.style.setProperty('--sky-low', mix(s.from[2], s.to[2], s.part));
  }
  var lit = false;
  addEventListener('scroll', function () {
    if (lit !== scrollY > 60) { lit = !lit; light(); }
  }, { passive: true });
  function minuteNow() {
    var d = between(DAY, film.currentTime);
    return Math.round(d.from[1] + (d.to[1] - d.from[1]) * d.part) % 1440;
  }
  function tell() {
    if (lit) light();
    var minute = minuteNow();
    var text = String(Math.floor(minute / 60)).padStart(2, '0') + ':' + String(minute % 60).padStart(2, '0');
    hour.textContent = text;
    slider.value = film.currentTime;
    slider.setAttribute('aria-valuetext', text);
  }
  // A machine that leaves out one picture in ten of the large film gets the smaller one. It takes
  // over where the film begins again: there the picture behind the video is the one to be seen.
  var smaller = null;
  var before = 0;
  function easier() {
    var again = film.currentTime < before - 10;
    before = film.currentTime;
    if (smaller) {
      if (!again || !wanted) return;
      film.src = smaller;
      film.removeEventListener('timeupdate', easier);
      run();
    } else if (smaller === null && film.videoWidth > 1600) {
      var shown = film.getVideoPlaybackQuality();
      if (shown.totalVideoFrames < 240 || shown.droppedVideoFrames < shown.totalVideoFrames / 10) return;
      smaller = '';
      fetch(film.dataset.light).then(function (r) { return r.ok ? r.blob() : Promise.reject(r.status); })
        .then(function (b) { smaller = URL.createObjectURL(b); }, function () { });
    }
  }
  function run() {
    if (wanted && visible && !document.hidden) {
      var started = film.play();
      // A browser that saves power may refuse; then it stands still and the button says so.
      if (started) started.catch(function (e) { if (e.name === 'NotAllowedError') { wanted = false; label(); } });
    } else film.pause();
    label();
  }
  function label() {
    button.setAttribute('aria-label', wanted ? 'Pause' : 'Play');
    button.querySelector('path').setAttribute('d', wanted ? 'M4 3h3.5v12H4zM10.5 3H14v12h-3.5z' : 'M5 2.5v13l10-6.5z');
  }
  if (film && slider) {
    document.querySelector('.hours').hidden = false;
    button.addEventListener('click', function () { wanted = !wanted; run(); });
    slider.addEventListener('input', function () {
      wanted = false;
      film.pause();
      film.currentTime = Math.min(slider.value, 19.95);
      label();
    });
    // Four times a second while it plays, which is often enough for a sky.
    film.addEventListener('timeupdate', tell);
    if (film.getVideoPlaybackQuality) film.addEventListener('timeupdate', easier);
    film.addEventListener('seeked', tell);
    tell();
    light();
    document.addEventListener('visibilitychange', run);
    calm.addEventListener('change', function () { wanted = !calm.matches; run(); });
    new IntersectionObserver(function (seen) {
      visible = seen[0].isIntersecting;
      root.classList.toggle('film', visible);
      light();
      run();
    }).observe(film);
  }

  // ---- Parts that come in ----------------------------------------------------------------
  root.classList.add('ready');
  var arrivals = new IntersectionObserver(function (seen) {
    seen.forEach(function (one) {
      if (one.isIntersecting) { one.target.classList.add('seen'); arrivals.unobserve(one.target); }
    });
  }, { rootMargin: '0px 0px -12% 0px' });
  all('.show').forEach(function (part) { arrivals.observe(part); });

  // ---- The live demo ---------------------------------------------------------------------
  // kpui's program and its fonts are two megabytes, so they come only when the demo is near.
  var live = document.getElementById('live');
  if (live) {
    var near = new IntersectionObserver(function (seen) {
      if (!seen[0].isIntersecting) return;
      near.disconnect();
      var program = document.createElement('script');
      program.src = 'gallery/kpui-gallery.js';
      document.body.appendChild(program);
    }, { rootMargin: '400px 0px' });
    near.observe(live);
  }

  // ---- The menu of a narrow window -------------------------------------------------------
  var menu = document.querySelector('.menu');
  if (menu) {
    menu.addEventListener('click', function (e) { if (e.target.closest('a')) menu.open = false; });
    menu.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && menu.open) { menu.open = false; menu.querySelector('summary').focus(); }
    });
    document.addEventListener('pointerdown', function (e) { if (!menu.contains(e.target)) menu.open = false; });
  }

  // ---- The views: one changes, one lights up ---------------------------------------------
  var picture = document.querySelector('.views');
  if (picture) {
    var views = Array.prototype.slice.call(picture.children);
    // An order that jumps about the window, the same every time.
    var order = [2, 5, 1, 7, 3, 6, 4, 0];
    var next = 0;
    var timer = 0;
    var lightUp = function () {
      var view = views[order[next++ % order.length]];
      view.classList.add('now');
      setTimeout(function () { view.classList.remove('now'); }, 420);
    };
    views[2].classList.add('now');
    new IntersectionObserver(function (seen) {
      clearInterval(timer);
      if (calm.matches) return;
      views[2].classList.remove('now');
      if (seen[0].isIntersecting) timer = setInterval(lightUp, 1100);
    }).observe(picture.parentNode);
  }

  all('.card').forEach(function (card) {
    card.addEventListener('pointermove', function (e) {
      var box = card.getBoundingClientRect();
      card.style.setProperty('--x', e.clientX - box.left + 'px');
      card.style.setProperty('--y', e.clientY - box.top + 'px');
    });
  });

  // ---- Two tabs for the code sample; arrow keys move between them as in a tab list -------
  var tabs = all('[role="tab"]');
  function select(tab) {
    tabs.forEach(function (t) {
      var on = t === tab;
      t.setAttribute('aria-selected', on);
      t.tabIndex = on ? 0 : -1;
      document.getElementById(t.getAttribute('aria-controls')).hidden = !on;
    });
  }
  tabs.forEach(function (tab, i) {
    tab.addEventListener('click', function () { select(tab); });
    tab.addEventListener('keydown', function (e) {
      if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
      var to = tabs[(i + (e.key === 'ArrowRight' ? 1 : tabs.length - 1)) % tabs.length];
      select(to);
      to.focus();
    });
  });

  // ---- Copying a line --------------------------------------------------------------------
  if (navigator.clipboard) all('.line').forEach(function (line) {
    var copy = document.createElement('button');
    copy.type = 'button';
    copy.textContent = 'Copy';
    copy.addEventListener('click', function () {
      navigator.clipboard.writeText(line.querySelector('code').textContent).then(function () {
        copy.textContent = 'Copied';
        setTimeout(function () { copy.textContent = 'Copy'; }, 1600);
      });
    });
    line.appendChild(copy);
  });
})();
