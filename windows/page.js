// Halo's eyes and hands in a web page. The same file is used in the laptop's and the phone's Halo browser.
(function () {
  if (window.__halo) return;
  var H = window.__halo = { list: [] };
  function clean(t) { return (t || '').replace(/[\u0000-\u001f\u200b-\u200f\ufeff]+/g, ' ').replace(/\s+/g, ' ').trim(); }
  function own(el) { var t = ''; for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3) t += n.nodeValue; return clean(t); }
  function words(el) { return clean(el.innerText === undefined ? el.textContent : el.innerText); }
  function byIds(el, a) { var d = el.ownerDocument; return clean((el.getAttribute(a) || '').split(/\s+/).map(function (i) { var x = i && d.getElementById(i); return x ? words(x) : ''; }).join(' ')); }
  function label(el) {
    var t = byIds(el, 'aria-labelledby') || clean(el.getAttribute('aria-label')); if (t) return t;
    if (el.labels && el.labels.length) { for (var i = 0; i < el.labels.length; i++) { var l = el.labels[i], c = ''; for (var n = l.firstChild; n; n = n.nextSibling) if (n !== el && !(n.contains && n.contains(el))) c += ' ' + (n.nodeType === 3 ? n.nodeValue : n.innerText || ''); else if (n !== el && n.contains && n.contains(el)) c += ' ' + own(n); t = clean(t + ' ' + c); } if (t) return t; }
    return clean(el.getAttribute('title')) || clean(el.getAttribute('placeholder'));
  }
  var ROLES = { button: 'button', link: 'link', checkbox: 'check box', switch: 'check box', radio: 'choice', tab: 'tab', menuitem: 'menu item', option: 'list item', treeitem: 'tree item', columnheader: 'column', textbox: 'text box', searchbox: 'text box', combobox: 'drop-down' };
  function kind(el) {
    var g = el.tagName, r = (el.getAttribute('role') || '').split(' ')[0];
    if (g === 'INPUT') { var y = (el.type || 'text').toLowerCase(); return y === 'hidden' ? '' : /^(button|submit|reset|image)$/.test(y) ? 'button' : y === 'checkbox' ? 'check box' : y === 'radio' ? 'choice' : y === 'file' ? 'file box' : y === 'number' ? 'number box' : 'text box'; }
    if (g === 'TEXTAREA') return 'text box'; if (g === 'SELECT') return 'drop-down'; if (ROLES[r] && !(r === 'combobox' && g !== 'INPUT' && el.querySelector('input'))) return ROLES[r];
    if (g === 'BUTTON' || g === 'SUMMARY') return 'button'; if (g === 'A' && (el.hasAttribute('href') || el.onclick)) return 'link'; if (g === 'TH') return 'column'; if (el.isContentEditable && !(el.parentElement && el.parentElement.isContentEditable)) return 'text box';
    return '';
  }
  function thing(el, k, dx, dy) {
    var r = el.getBoundingClientRect();
    // A line of text is as wide as its words, not as the page.
    if (k === 'text') { var q = null; for (var c = el.firstChild; c; c = c.nextSibling) if (c.nodeType === 3 && clean(c.nodeValue)) { var g = el.ownerDocument.createRange(); g.selectNodeContents(c); var b = g.getBoundingClientRect(); if (!b.width) continue; q = q ? { left: Math.min(q.left, b.left), top: Math.min(q.top, b.top), right: Math.max(q.right, b.right), bottom: Math.max(q.bottom, b.bottom) } : { left: b.left, top: b.top, right: b.right, bottom: b.bottom }; } if (!q) return null; r = { left: q.left, top: q.top, bottom: q.bottom, width: q.right - q.left, height: q.bottom - q.top }; }
    if (r.width < 2 || r.height < 2) return null; var s = getComputedStyle(el); if (s.visibility === 'hidden' || s.display === 'none' || +s.opacity === 0 && k === 'text') return null;
    var box = k === 'text box' || k === 'number box', name, v = '', secret = false;
    if (box || k === 'drop-down' || k === 'check box' || k === 'choice' || k === 'file box') name = label(el) || (el.tagName === 'INPUT' || el.tagName === 'SELECT' || el.tagName === 'TEXTAREA' || el.isContentEditable ? '' : words(el)); else if (k === 'button' || k === 'link') name = byIds(el, 'aria-labelledby') || clean(el.getAttribute('aria-label')) || (el.tagName === 'INPUT' ? clean(el.value || el.alt || el.type) : words(el)) || clean(el.title) || clean((el.querySelector && (el.querySelector('img[alt]') || {}).alt) || (el.querySelector('svg title') || {}).textContent); else name = k === 'text' ? own(el) : words(el);
    if (el.type === 'password' || el.autocomplete === 'one-time-code' || /cc-(number|csc)/.test(el.autocomplete || '')) secret = true; else if (k === 'drop-down') v = el.tagName === 'SELECT' ? clean(el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : '') : clean(el.value || words(el)); else if (box) v = el.isContentEditable ? words(el) : el.value; else if (k === 'check box' || k === 'choice') v = (el.checked !== undefined ? el.checked : el.getAttribute('aria-checked') === 'true') ? 'on' : 'off';
    if (k === 'text' && !name) return null; var x = r.left + dx, y = r.top + dy, w = el.ownerDocument.defaultView;
    return { n: name.slice(0, 200), k: k, id: el.id || '', v: (v || '').slice(0, 400), x: Math.round(x + w.scrollX), y: Math.round(y + w.scrollY), w: Math.round(r.width), h: Math.round(r.height), o: r.bottom < 0 || r.top > innerHeight, d: !!(el.disabled || el.getAttribute('aria-disabled') === 'true'), s: secret, t: box };
  }
  function walk(root, dx, dy, out, els) {
    var all = root.querySelectorAll('*');
    for (var i = 0; i < all.length && out.length < 4000; i++) {
      var el = all[i], g = el.tagName; if (/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|HEAD|META|LINK|OPTION|OPTGROUP|TITLE|BR|HR)$/.test(g)) continue;
      if (g === 'IFRAME' || g === 'FRAME') { var d = null; try { d = el.contentDocument; } catch (e) { } if (d && d.body) { var r = el.getBoundingClientRect(); walk(d, dx + r.left, dy + r.top, out, els); } continue; }
      if (el.shadowRoot) walk(el.shadowRoot, dx, dy, out, els);
      var k = kind(el); if (!k) { if (!own(el)) continue; var up = el.parentElement && el.parentElement.closest('a[href],button,[role=button],[role=tab],[role=menuitem],[role=option],th'); if (up) continue; k = 'text'; }
      var t = thing(el, k, dx, dy); if (t) { t.i = els.length; els.push(el); out.push(t); }
    }
  }
  H.see = function () { var out = [], els = []; walk(document, 0, 0, out, els); H.list = els; return { url: location.href, title: document.title, ready: document.readyState, things: out }; };
  function at(i) { var el = H.list[i]; if (!el || !el.isConnected) throw new Error('gone'); return el; }
  H.press = function (i, how) {
    var el = at(i); el.scrollIntoView({ block: 'center', inline: 'center' }); if (el.focus) try { el.focus({ preventScroll: true }); } catch (e) { }
    if (how === 'double' || how === 'right') { var r = el.getBoundingClientRect(), o = { bubbles: true, cancelable: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2, button: how === 'right' ? 2 : 0 }; if (how === 'right') el.dispatchEvent(new MouseEvent('contextmenu', o)); else { el.click(); el.click(); el.dispatchEvent(new MouseEvent('dblclick', o)); } return 'ok'; }
    var p = { bubbles: true, cancelable: true, composed: true, view: window }; ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (n) { el.dispatchEvent(new (n[0] === 'p' && window.PointerEvent ? PointerEvent : MouseEvent)(n, p)); });
    // Answered first: the click may take the page away.
    setTimeout(function () { el.click(); }, 0); return 'ok';
  };
  function tell(el) { ['input', 'change'].forEach(function (n) { el.dispatchEvent(new Event(n, { bubbles: true })); }); }
  H.write = function (i, text, add) {
    var el = at(i); el.scrollIntoView({ block: 'center' }); el.focus(); if (el.type === 'password') throw new Error('password'); if (!el.isContentEditable && !/^(INPUT|TEXTAREA)$/.test(el.tagName)) throw new Error('no box');
    if (el.isContentEditable) { var s = getSelection(), r = document.createRange(); r.selectNodeContents(el); if (add) r.collapse(false); s.removeAllRanges(); s.addRange(r); document.execCommand('insertText', false, text); return words(el); }
    if (el.type === 'date') { var m = /^(\d\d?)\/(\d\d?)\/(\d{4})$/.exec(text); if (m) text = m[3] + '-' + ('0' + m[1]).slice(-2) + '-' + ('0' + m[2]).slice(-2); }
    var w = el.ownerDocument.defaultView, proto = el.tagName === 'TEXTAREA' ? w.HTMLTextAreaElement : w.HTMLInputElement, set = Object.getOwnPropertyDescriptor(proto.prototype, 'value').set; set.call(el, (add ? el.value : '') + text); tell(el); return el.value;
  };
  H.choose = function (i, text) {
    var el = at(i), want = clean(text).toLowerCase(); if (el.tagName !== 'SELECT') return 'custom'; var o = Array.prototype.slice.call(el.options), hit = o.filter(function (x) { return clean(x.text).toLowerCase() === want; })[0] || o.filter(function (x) { return x.value.toLowerCase() === want; })[0] || o.filter(function (x) { return clean(x.text).toLowerCase().indexOf(want) >= 0; }); if (Array.isArray(hit)) { if (hit.length !== 1) return ''; hit = hit[0]; }
    el.focus(); el.selectedIndex = hit.index; tell(el); return 'ok';
  };
  H.key = function (k) {
    var el = document.activeElement || document.body, map = { enter: ['Enter', 13], tab: ['Tab', 9], esc: ['Escape', 27], down: ['ArrowDown', 40], up: ['ArrowUp', 38], left: ['ArrowLeft', 37], right: ['ArrowRight', 39], pagedown: ['PageDown', 34], pageup: ['PageUp', 33], home: ['Home', 36], end: ['End', 35], space: [' ', 32] }[k]; if (!map) return ''; var o = { key: map[0], code: map[0], keyCode: map[1], which: map[1], bubbles: true, cancelable: true }, go = el.dispatchEvent(new KeyboardEvent('keydown', o)); el.dispatchEvent(new KeyboardEvent('keypress', o)); el.dispatchEvent(new KeyboardEvent('keyup', o));
    if (go && k === 'enter' && el.form) setTimeout(function () { var b = el.form.querySelector('[type=submit],button:not([type])'); if (b) b.click(); else if (el.form.requestSubmit) el.form.requestSubmit(); }, 0); if (go && (k === 'pagedown' || k === 'pageup')) scrollBy(0, (k === 'pagedown' ? .9 : -.9) * innerHeight); if (go && k === 'end') scrollTo(0, document.body.scrollHeight); if (go && k === 'home') scrollTo(0, 0); return 'ok';
  };

  // ---- Watching the user, when they teach. A password is never sent, only that there was one.
  H.watch = function (post) {
    if (H.watching) return; H.watching = true;
    function send(what, el, more) { var s = H.see(), i = H.list.indexOf(el); while (i < 0 && el && el.parentElement) { el = el.parentElement; i = H.list.indexOf(el); } var m = { what: what, i: i, page: s }; for (var k in more || {}) m[k] = more[k]; post(m); }
    function real(e) { var p = e.composedPath ? e.composedPath()[0] : e.target; var r = p.closest && p.closest('a,button,input,select,textarea,summary,[role],[onclick],label'); if (r && r.tagName === 'LABEL' && r.control) r = r.control; return r || p; }
    // Leaving a box and clicking elsewhere is one moment. What was typed comes first.
    var dirty = null; addEventListener('input', function (e) { if (!e.target.isContentEditable && /^(INPUT|TEXTAREA)$/.test(e.target.tagName) && !/^(checkbox|radio|file)$/.test(e.target.type)) dirty = e.target; }, true);
    function flush(el) { if (!el || dirty !== el) return; dirty = null; if (el.type === 'password') send('secret', el); else send('type', el, { text: el.value }); }
    addEventListener('mousedown', function (e) { if (e.isTrusted === false) return; flush(dirty); var el = real(e); if (el.tagName === 'SELECT' || el.tagName === 'OPTION') return; send(e.button === 2 ? 'right' : 'click', el); }, true);
    addEventListener('change', function (e) { var el = e.target; if (dirty === el) { flush(el); return; } if (/^(INPUT|TEXTAREA)$/.test(el.tagName) && !/^(checkbox|radio|file)$/.test(el.type)) return; if (el.type === 'checkbox' || el.type === 'radio') return; if (el.type === 'file') { send('file', el, { text: Array.prototype.map.call(el.files, function (f) { return f.name; }).join(', ') }); return; } if (el.tagName === 'SELECT') send('choose', el, { text: clean(el.options[el.selectedIndex].text) }); }, true);
    addEventListener('blur', function (e) { var el = e.target; if (el && el.isContentEditable) send('type', el, { text: words(el) }); }, true);
    addEventListener('keydown', function (e) { if (e.key === 'Enter' && e.target.tagName !== 'TEXTAREA' && !e.target.isContentEditable) { flush(e.target); send('key', e.target, { text: 'enter' }); } }, true);
    addEventListener('copy', function () { var t = clean(String(getSelection())); if (t) send('copy', document.activeElement, { text: t.slice(0, 300) }); }, true);
    var last = ''; function look() { var s = H.see(), g = s.things.filter(function (t) { return t.k !== 'text box'; }).map(function (t) { return t.n; }).join('|').slice(0, 4000); if (g !== last) { last = g; post({ what: 'page', page: s }); } } setInterval(look, 700); setTimeout(look, 150);
  };
})();
