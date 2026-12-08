(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;


  /* Sticky nav shadow */
  const nav = document.querySelector('.nav');
  const onScroll = () => nav.classList.toggle('scrolled', scrollY > 8);
  addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  /* Scroll reveal, with a small stagger for siblings */
  const reveals = document.querySelectorAll('.reveal');
  reveals.forEach((el) => {
    const sibs = [...el.parentElement.children].filter((c) => c.classList.contains('reveal'));
    el.style.setProperty('--d', `${Math.min(sibs.indexOf(el), 6) * 0.08}s`);
  });
  const io = new IntersectionObserver((entries) => {
    entries.forEach((e) => {
      if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); }
    });
  }, { threshold: 0.15, rootMargin: '0px 0px -40px 0px' });
  reveals.forEach((el) => io.observe(el));
  // Hero is above the fold: animate it in on load rather than waiting for the observer
  requestAnimationFrame(() => requestAnimationFrame(() =>
    document.querySelectorAll('.hero .reveal').forEach((el) => { el.classList.add('in'); io.unobserve(el); })));

  /* Hero before/after counter: 4.2 MB -> 0.38 MB, looping */
  const afterEl = document.getElementById('after');
  const bar = document.getElementById('barFill');
  const FROM = 4.2, TO = 0.38;
  const fmt = (mb) => (mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.round(mb * 1024)} KB`);
  function runCounter() {
    if (reduce) { afterEl.textContent = fmt(TO); bar.style.width = `${(TO / FROM) * 100}%`; return; }
    const dur = 2000; let start;
    bar.style.width = '100%';
    afterEl.textContent = fmt(FROM);
    requestAnimationFrame(() => { bar.style.width = `${(TO / FROM) * 100}%`; });
    const step = (t) => {
      start ??= t;
      const p = Math.min((t - start) / dur, 1);
      const eased = 1 - Math.pow(1 - p, 3);
      afterEl.textContent = fmt(FROM + (TO - FROM) * eased);
      if (p < 1) requestAnimationFrame(step);
      else setTimeout(runCounter, 3500);
    };
    setTimeout(() => requestAnimationFrame(step), 600);
  }
  runCounter();

  /* Smart Auto pipeline: light up steps one by one when visible */
  const pipeline = document.getElementById('pipeline');
  const pipeSteps = [...pipeline.querySelectorAll('.pipe-step')];
  let pipeTimer = null;
  function playPipeline() {
    let i = 0;
    pipeSteps.forEach((s) => s.classList.remove('active', 'done'));
    clearInterval(pipeTimer);
    pipeTimer = setInterval(() => {
      if (i > 0) pipeSteps[i - 1].classList.replace('active', 'done');
      if (i < pipeSteps.length) { pipeSteps[i].classList.add('active'); i++; }
      else { clearInterval(pipeTimer); setTimeout(() => pipelineVisible && playPipeline(), 2500); }
    }, 900);
  }
  let pipelineVisible = false;
  new IntersectionObserver(([e]) => {
    const was = pipelineVisible;
    pipelineVisible = e.isIntersecting;
    if (pipelineVisible && !was) {
      if (reduce) pipeSteps.forEach((s) => s.classList.add('done'));
      else playPipeline();
    }
  }, { threshold: 0.4 }).observe(pipeline);

  /* Savings estimator */
  const count = document.getElementById('count');
  const size = document.getElementById('size');
  const seg = document.querySelectorAll('.segmented button');
  const ring = document.getElementById('ring');
  const CIRC = 2 * Math.PI * 52;
  let ratio = 0.65;
  const nf = new Intl.NumberFormat();
  const human = (mb) => (mb >= 1024 ? `${(mb / 1024).toFixed(1)} GB` : `${Math.round(mb)} MB`);
  function update() {
    const n = +count.value, s = +size.value;
    const total = n * s, after = total * (1 - ratio);
    document.getElementById('countOut').textContent = nf.format(n);
    document.getElementById('sizeOut').textContent = `${s.toFixed(1)} MB`;
    document.getElementById('nowOut').textContent = human(total);
    document.getElementById('afterOut').textContent = human(after);
    document.getElementById('savedOut').textContent = human(total - after);
    document.getElementById('pct').textContent = `${Math.round(ratio * 100)}%`;
    ring.style.strokeDashoffset = CIRC * (1 - ratio);
  }
  count.addEventListener('input', update);
  size.addEventListener('input', update);
  seg.forEach((b) => b.addEventListener('click', () => {
    seg.forEach((x) => { x.classList.remove('on'); x.setAttribute('aria-checked', 'false'); });
    b.classList.add('on'); b.setAttribute('aria-checked', 'true');
    ratio = +b.dataset.r;
    update();
  }));
  ring.style.strokeDasharray = CIRC;
  // Animate the ring in when it first comes into view
  new IntersectionObserver(([e], obs) => {
    if (e.isIntersecting) { update(); obs.disconnect(); }
  }, { threshold: 0.4 }).observe(ring);

  /* Privacy cloud slash */
  const pv = document.querySelector('.privacy-visual');
  new IntersectionObserver(([e]) => { if (e.isIntersecting) pv.classList.add('in'); }, { threshold: 0.5 }).observe(pv);

  /* Gallery: drag to scroll on desktop */
  const g = document.getElementById('gallery');
  let down = false, sx = 0, sl = 0;
  g.addEventListener('pointerdown', (e) => { if (e.pointerType !== 'mouse') return; down = true; sx = e.clientX; sl = g.scrollLeft; g.style.scrollSnapType = 'none'; g.style.cursor = 'grabbing'; });
  addEventListener('pointerup', () => { if (!down) return; down = false; g.style.scrollSnapType = ''; g.style.cursor = ''; });
  g.addEventListener('pointermove', (e) => { if (down) { e.preventDefault(); g.scrollLeft = sl - (e.clientX - sx); } });
  g.addEventListener('dragstart', (e) => e.preventDefault());
})();
