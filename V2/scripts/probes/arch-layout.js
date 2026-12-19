(() => {
  const box = (sel) => {
    const el = document.querySelector(sel);
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height), right: Math.round(r.right), bottom: Math.round(r.bottom) };
  };
  const overlap = (a, b) => {
    if (!a || !b) return false;
    return !(a.right <= b.x || b.right <= a.x || a.bottom <= b.y || b.bottom <= a.y);
  };
  const gpt = box('.panel.gpt');
  const elder = box('.panel.elder');
  const back = box('.panel.back');
  const child = box('.panel.child');
  const a1 = box('.side-arrow');
  const a2 = box('.side-arrow + .panel + .side-arrow') || box('.side-arrow:last-of-type');
  return { gpt, elder, back, child, arrows: [a1, a2], overlapBackElder: overlap(back, elder), overlapChildBack: overlap(child, back), docH: document.documentElement.scrollHeight };
})()
