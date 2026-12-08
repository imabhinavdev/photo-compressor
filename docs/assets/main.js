(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const $ = (id) => document.getElementById(id);

  /* Nav hairline once the page scrolls */
  const nav = document.querySelector('.nav');
  const onScroll = () => nav.classList.toggle('scrolled', scrollY > 4);
  addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  /* Hero readout: the real 209.9 KB -> 22.3 KB result from the app */
  const FROM = 209.9, TO = 22.3;
  const heroTo = $('heroTo'), heroPct = $('heroPct'), heroBar = $('heroBar');
  const paint = (kb) => {
    heroTo.textContent = `${kb.toFixed(1)} KB`;
    heroPct.textContent = ((1 - kb / FROM) * 100).toFixed(1);
    heroBar.style.transform = `scaleX(${kb / FROM})`;
  };
  if (reduce) paint(TO);
  else {
    const dur = 1600, delay = 900; let t0;
    const tick = (t) => {
      t0 ??= t;
      const p = Math.min((t - t0) / dur, 1);
      paint(FROM + (TO - FROM) * (1 - Math.pow(1 - p, 4)));
      if (p < 1) requestAnimationFrame(tick);
    };
    setTimeout(() => requestAnimationFrame(tick), delay);
  }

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
  function update() {
    const ratio = +document.querySelector('input[name="preset"]:checked').value;
    const n = +count.value, s = +size.value;
    const total = n * s, after = total * (1 - ratio);
    $('countOut').textContent = nf.format(n);
    $('sizeOut').textContent = `${s.toFixed(1)} MB`;
    count.setAttribute('aria-valuetext', `${nf.format(n)} photos`);
    size.setAttribute('aria-valuetext', `${s.toFixed(1)} megabytes`);
    $('nowOut').textContent = human(total);
    $('afterOut').textContent = human(after);
    $('savedOut').textContent = human(total - after);
    $('afterBar').style.transform = `scaleX(${1 - ratio})`;
    syncSlider(count); syncSlider(size);
  }
  [count, size].forEach((el) => el.addEventListener('input', update));
  document.querySelectorAll('input[name="preset"]').forEach((r) => r.addEventListener('change', update));
  update();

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
