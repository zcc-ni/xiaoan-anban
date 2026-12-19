(() => {
  const bad = [];
  const all = document.querySelectorAll('body *');
  for (const el of all) {
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden') continue;
    if (el.closest('svg')) continue;
    if (el.scrollWidth > el.clientWidth + 2 && el.clientWidth > 0) {
      bad.push({ tag: el.tagName, cls: (el.className || '').toString().slice(0, 60), sw: el.scrollWidth, cw: el.clientWidth, text: (el.textContent || '').trim().slice(0, 40) });
    }
  }
  return { badCount: bad.length, bad: bad.slice(0, 25), doc: { w: document.documentElement.scrollWidth, h: document.documentElement.scrollHeight } };
})()
