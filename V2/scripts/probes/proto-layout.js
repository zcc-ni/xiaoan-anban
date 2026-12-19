(() => {
  const rect = (el) => { const r = el.getBoundingClientRect(); return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height), right: Math.round(r.right), bottom: Math.round(r.bottom) }; };
  const phone = document.querySelector('.phone');
  const screen = document.querySelector('.phone-screen');
  const app = document.getElementById('app');
  const bad = [];
  const clipped = [];
  for (const el of document.querySelectorAll('.phone-screen *')) {
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden' || el.closest('svg')) continue;
    const cls = (el.className || '').toString();
    if (el.scrollWidth > el.clientWidth + 2 && el.clientWidth > 0 && !cls.includes('battery')) {
      bad.push({ tag: el.tagName, cls: cls.slice(0, 55), sw: el.scrollWidth, cw: el.clientWidth, text: (el.textContent || '').trim().slice(0, 35) });
    }
    if (!el.closest('.scroll-area') && cs.overflowY === 'hidden' && el.scrollHeight > el.clientHeight + 2 && el.clientHeight > 0) {
      clipped.push({ tag: el.tagName, cls: cls.slice(0, 55), sh: el.scrollHeight, ch: el.clientHeight });
    }
  }
  const areas = Array.from(document.querySelectorAll('.scroll-area')).map((el) => ({ ch: el.clientHeight, sh: el.scrollHeight, cw: el.clientWidth, sw: el.scrollWidth }));
  return {
    viewport: { w: innerWidth, h: innerHeight },
    body: { w: document.body.scrollWidth, h: document.body.scrollHeight },
    screen: document.getElementById('phone-screen').dataset.screen,
    phone: phone ? rect(phone) : null,
    phoneScreen: screen ? rect(screen) : null,
    app: app ? rect(app) : null,
    badCount: bad.length,
    bad: bad.slice(0, 15),
    clippedCount: clipped.length,
    clipped: clipped.slice(0, 15),
    scrollAreas: areas
  };
})()
