#!/usr/bin/env python3
# usage: python3 layout.py page.html ...  -> widgets/elements that stick out of their widget or phone screen (numbers only)
import subprocess, sys, os, tempfile, re
here = os.path.dirname(os.path.abspath(__file__))
probe = r"""
<script>
const f = document.createElement('iframe'); f.style.width='1500px'; f.style.height='4000px'; f.src = location.hash.slice(1);
f.onload = () => setTimeout(() => {
  const d = f.contentDocument, out = [];
  const tag = e => (e.className && typeof e.className === 'string' ? e.className.split(' ').slice(0,3).join('.') : e.tagName) + (e.textContent.trim() ? ' "' + e.textContent.trim().slice(0,30) + '"' : '');
  for (const box of d.querySelectorAll('.wg, .screen')) {
    const b = box.getBoundingClientRect();
    for (const e of box.querySelectorAll('*')) {
      if (e.closest('.wg, .screen') !== box && box.classList.contains('screen') && e.closest('.wg')) continue;
      const r = e.getBoundingClientRect(); if (!r.width || !r.height) continue;
      const over = Math.max(b.left - r.left, r.right - b.right, b.top - r.top, box.classList.contains('screen') ? 0 : r.bottom - b.bottom);
      if (over > 2 && !e.closest('.scroll')) out.push((box.classList.contains('wg') ? 'WIDGET ' + tag(box).slice(0,40) : 'SCREEN') + ' :: ' + tag(e) + ' +' + Math.round(over) + 'px');
    }
    if (box.classList.contains('wg') && box.closest('.phone')) { const s = box.closest('.screen').getBoundingClientRect(); if (b.right > s.right + 1 || b.left < s.left - 1) out.push('WIDGET outside phone :: ' + tag(box).slice(0,50)); }
  }
  document.body.insertAdjacentHTML('beforeend', '<pre id=res>' + (d.querySelectorAll('.wg, .screen').length ? '' : 'NOTHING MEASURED (' + d.URL + ')') + [...new Set(out)].join('\n').replace(/</g,'&lt;') + '</pre>');
}, 800);
document.body.appendChild(f);
</script>"""
tmp = os.path.join(here, '.probe.html'); open(tmp, 'w').write('<!doctype html><body>' + probe)
for page in sys.argv[1:]:
    url = 'file://' + tmp + '#' + os.path.basename(page)
    dom = subprocess.run(['chromium', '--headless=new', '--disable-gpu', '--allow-file-access-from-files', '--virtual-time-budget=4000', '--dump-dom', url], capture_output=True, text=True, timeout=60).stdout
    m = re.search(r'<pre id="res">(.*?)</pre>', dom, re.S)
    res = (m.group(1).strip() if m else 'NO RESULT')
    print(f'== {page}: ' + ('OK' if not res else '\n' + res.replace('&lt;','<').replace('&amp;','&').replace('&quot;','"')))
os.remove(tmp)
