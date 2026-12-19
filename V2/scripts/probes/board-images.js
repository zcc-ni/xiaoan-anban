(() => {
  const imgs = Array.from(document.images).map((img) => ({ src: img.getAttribute('src'), complete: img.complete, naturalWidth: img.naturalWidth, naturalHeight: img.naturalHeight, shownW: Math.round(img.getBoundingClientRect().width), shownH: Math.round(img.getBoundingClientRect().height) }));
  return { images: imgs, doc: { w: document.documentElement.scrollWidth, h: document.documentElement.scrollHeight } };
})()
