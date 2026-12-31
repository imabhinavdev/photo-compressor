(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const $ = (id) => document.getElementById(id);

  /* Nav hairline once the page scrolls */
  const nav = document.querySelector('.nav');
  const onScroll = () => nav.classList.toggle('scrolled', scrollY > 4);
  addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  /* Download button: matches the visitor's device, and the small menu changes it */
  const repo = 'imabhinavdev/photo-compressor';
  const page = `https://github.com/${repo}/releases`;
  const DEVICES = {
    android: { name: 'Android', note: 'Android 10 and newer', url: `${page}/latest`, steps: 'android', file: /^PhotoCompressor-v.*\.apk$/ },
    windows: { name: 'Windows', note: 'Windows 10 and 11, 64-bit', url: page, steps: 'windows', file: /^PhotoCompressor-Windows\.exe$/ },
    mac: { name: 'Mac', note: 'For M1 and newer. Older Mac? Choose Intel', url: page, steps: 'mac', file: /^PhotoCompressor-Mac-AppleSilicon\.dmg$/ },
    'mac-intel': { name: 'Mac (Intel)', note: 'Intel Macs, macOS 12 and newer', url: page, steps: 'mac', file: /^PhotoCompressor-Mac-Intel\.dmg$/ },
  };
  let device, note, chosen = false;
  const showDevice = () => {
    const d = DEVICES[device];
    document.querySelectorAll('[data-get]').forEach((el) => {
      el.querySelector('[data-get-btn]').href = d.missing ? '#desktop' : d.url;
      el.querySelector('[data-get-label]').textContent = d.missing ? `Coming soon for ${d.name}` : `Download for ${d.name}`;
      el.querySelector('[data-get-note]').textContent = d.missing ? 'Being tested right now' : note ?? d.note;
      el.querySelector('[data-get-select]').value = device;
    });
    document.querySelectorAll('[data-steps]').forEach((el) => { el.hidden = el.dataset.steps !== d.steps; });
    showView(device === 'android' ? 'phone' : 'desktop');
  };
  const setDevice = (key, text) => { device = key; note = text; showDevice(); };
  /* Ask GitHub for the newest file of each kind. Without an answer the button opens the release page. */
  fetch(`https://api.github.com/repos/${repo}/releases?per_page=50`)
    .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
    .then((releases) => {
      const files = releases.filter((r) => !r.draft && !r.prerelease).flatMap((r) => r.assets);
      Object.values(DEVICES).forEach((d) => {
        const file = files.find((f) => d.file.test(f.name));
        if (file) d.url = file.browser_download_url; else d.missing = true;
      });
      showDevice();
    })
    .catch(() => { /* The release page links stay */ });
  const visitor = document.documentElement.dataset.visitor;
  if (visitor === 'apple-mobile') setDevice('android', 'There is no iPhone or iPad version');
  else if (visitor === 'linux') setDevice('android', 'There is no Linux version');
  else setDevice(visitor);
  if (visitor === 'mac') {
    /* Only Chrome and Edge can tell which chip a Mac has */
    navigator.userAgentData?.getHighEntropyValues?.(['architecture']).then(({ architecture }) => {
      if (chosen) return;
      if (architecture === 'x86') setDevice('mac-intel');
      else if (architecture === 'arm') setDevice('mac', 'macOS 12 and newer');
    }).catch(() => {});
  }
  document.querySelectorAll('[data-get-other]').forEach((el) => { el.hidden = false; });
  document.querySelectorAll('[data-get-select]').forEach((el) => el.addEventListener('change', () => { chosen = true; setDevice(el.value); }));

  /* Hero readout: count each real result down from the original size (values in MB) */
  const mbText = (mb) => (mb < 1 ? `${(mb * 1024).toFixed(1)} KB` : `${mb.toFixed(1)} MB`);
  const readouts = [...document.querySelectorAll('.readout-item')].map((el) => ({
    from: +el.dataset.from, to: +el.dataset.to,
    text: el.querySelector('.readout-to'), final: el.querySelector('.readout-to').textContent,
    bar: el.querySelector('.readout-track span'),
  }));
  const paint = (p) => readouts.forEach((r) => {
    const mb = r.from + (r.to - r.from) * p;
    r.text.textContent = p === 1 ? r.final : mbText(mb);
    r.bar.style.transform = `scaleX(${mb / r.from})`;
  });
  if (reduce) paint(1);
  else {
    const dur = 1600, delay = 900; let t0;
    paint(0);
    const tick = (t) => {
      t0 ??= t;
      const p = Math.min((t - t0) / dur, 1);
      paint(p === 1 ? 1 : 1 - Math.pow(1 - p, 4));
      if (p < 1) requestAnimationFrame(tick);
    };
    setTimeout(() => requestAnimationFrame(tick), delay);
  }

  /* Before and after: drag, tap or use the arrow keys. Sways once so people see that it moves. */
  const box = $('compareBox'), range = $('compareRange');
  const setPos = (v) => box.style.setProperty('--pos', `${v}%`);
  let touched = false;
  range.addEventListener('input', () => { touched = true; setPos(range.value); });
  if (!reduce) {
    const hint = new IntersectionObserver(([e]) => {
      if (!e.isIntersecting) return;
      hint.disconnect();
      let t0;
      const sway = (t) => {
        if (touched) return;
        t0 ??= t;
        const p = Math.min((t - t0) / 2200, 1);
        setPos(50 + Math.sin(p * Math.PI * 2) * 22);
        if (p < 1) requestAnimationFrame(sway);
      };
      requestAnimationFrame(sway);
    }, { threshold: 0.6 });
    hint.observe(box);
  }

  /* App recording: plays only while visible, never on its own with reduced motion */
  const demo = $('demo'), demoBtn = $('demoBtn');
  let wanted = !reduce;
  const showState = () => {
    demoBtn.querySelector('span').textContent = demo.paused ? 'Play' : 'Pause';
    demoBtn.querySelector('use').setAttribute('href', demo.paused ? '#i-play' : '#i-pause');
  };
  const play = () => demo.play().catch(() => { /* Autoplay blocked: the Play button still works */ });
  demo.addEventListener('play', showState);
  demo.addEventListener('pause', showState);
  demoBtn.addEventListener('click', () => { wanted = demo.paused; wanted ? play() : demo.pause(); });
  new IntersectionObserver(([e]) => {
    if (e.isIntersecting && wanted) play(); else demo.pause();
  }, { threshold: 0.35 }).observe(demo);

  /* Advanced settings: swap between the two real screens */
  const advBtn = $('advBtn'), shots = $('advShots');
  const [closedShot, openShot] = shots.querySelectorAll('img');
  const closedAlt = closedShot.alt;
  const openAlt = 'The same screen with Advanced settings open: quality, resize, output format, location and camera info, and saving';
  advBtn.addEventListener('click', () => {
    const on = advBtn.getAttribute('aria-pressed') !== 'true';
    advBtn.setAttribute('aria-pressed', on);
    shots.classList.toggle('open', on);
    closedShot.alt = on ? '' : closedAlt;
    openShot.alt = on ? openAlt : '';
  });

  /* Smart Auto flow: light up each step when the panel is in view */
  const flow = $('flow');
  const flowList = flow.querySelector('ol');
  const items = [...flow.querySelectorAll('li')];
  let timer;
  const setStep = (n) => {
    items.forEach((li, i) => li.classList.toggle('on', i < n));
    flowList.style.setProperty('--progress', Math.max(0, n - 1) / (items.length - 1));
  };
  new IntersectionObserver(([e]) => {
    clearInterval(timer);
    if (!e.isIntersecting) return;
    if (reduce) { setStep(items.length); return; }
    let n = 0; setStep(0);
    timer = setInterval(() => {
      setStep(++n);
      if (n >= items.length) clearInterval(timer);
    }, 650);
  }, { threshold: 0.5 }).observe(flow);

  /* Savings estimator */
  const count = $('count'), size = $('size');
  const nf = new Intl.NumberFormat('en');
  const human = (mb) => (mb >= 1000 ? `${(mb / 1024).toFixed(1)} GB` : `${Math.round(mb)} MB`);
  const syncSlider = (el) => {
    const p = ((el.value - el.min) / (el.max - el.min)) * 100;
    el.style.setProperty('--slider-progress', `${p}%`);
  };
  /* Photos: typical share saved. Videos: MB per minute the app aims for at 1080p30, sound included. */
  const KINDS = {
    photos: { count: [10, 10000, 10, 1000], size: [0.5, 12, 0.1, 3], labels: ['Photos', 'Average size', 'Maximum'],
      after: (s, preset) => s * (1 - { high: 0.45, balanced: 0.65, small: 0.8 }[preset]) },
    videos: { count: [1, 300, 1, 60], size: [60, 200, 5, 125], labels: ['Minutes of video', 'Size per minute', 'Smallest'],
      after: (s, preset) => Math.min(s, { high: 61, balanced: 38, small: 20 }[preset]) },
  };
  const picked = (name) => document.querySelector(`input[name="${name}"]:checked`).value;
  const setKind = () => {
    const k = KINDS[picked('kind')];
    [[count, k.count], [size, k.size]].forEach(([el, [min, max, step, value]]) => Object.assign(el, { min, max, step, value }));
    [$('countLabel').textContent, $('sizeLabel').textContent, $('smallLabel').textContent] = k.labels;
    update();
  };
  function update() {
    const kind = picked('kind'), video = kind === 'videos';
    const n = +count.value, s = +size.value;
    const ratio = KINDS[kind].after(s, picked('preset')) / s;
    const total = n * s, after = total * ratio;
    $('countOut').textContent = nf.format(n);
    $('sizeOut').textContent = video ? `${s} MB` : `${s.toFixed(1)} MB`;
    count.setAttribute('aria-valuetext', `${nf.format(n)} ${video ? 'minutes' : 'photos'}`);
    size.setAttribute('aria-valuetext', `${video ? s : s.toFixed(1)} megabytes`);
    $('nowOut').textContent = human(total);
    $('afterOut').textContent = human(after);
    $('savedOut').textContent = human(total - after);
    $('afterBar').style.transform = `scaleX(${ratio})`;
    syncSlider(count); syncSlider(size);
  }
  [count, size].forEach((el) => el.addEventListener('input', update));
  document.querySelectorAll('input[name="preset"]').forEach((r) => r.addEventListener('change', update));
  document.querySelectorAll('input[name="kind"]').forEach((r) => r.addEventListener('change', setKind));
  setKind();

  /* Screenshot gallery: arrow buttons + drag with a mouse */
  const g = $('gallery'), prev = $('prev'), next = $('next');
  const stepSize = () => (g.querySelector('.shot')?.offsetWidth ?? 250) + 28;
  prev.addEventListener('click', () => g.scrollBy({ left: -stepSize(), behavior: reduce ? 'auto' : 'smooth' }));
  next.addEventListener('click', () => g.scrollBy({ left: stepSize(), behavior: reduce ? 'auto' : 'smooth' }));
  const edges = () => {
    prev.disabled = g.scrollLeft <= 2;
    next.disabled = g.scrollLeft + g.clientWidth >= g.scrollWidth - 2;
  };
  g.addEventListener('scroll', edges, { passive: true });
  addEventListener('resize', edges);
  edges();

  let drag = null;
  g.addEventListener('pointerdown', (e) => {
    if (e.pointerType !== 'mouse') return;
    drag = { x: e.clientX, left: g.scrollLeft };
    g.style.scrollSnapType = 'none';
  });
  addEventListener('pointermove', (e) => { if (drag) g.scrollLeft = drag.left - (e.clientX - drag.x); });
  addEventListener('pointerup', () => { if (!drag) return; drag = null; g.style.scrollSnapType = ''; });
  g.addEventListener('dragstart', (e) => e.preventDefault());
})();
