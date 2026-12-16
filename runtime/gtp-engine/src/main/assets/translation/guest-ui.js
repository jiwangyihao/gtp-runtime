function installGuestUi(expected, nonce, key, owner, permitted, dictionaryJson, imagesJson, templatesJson) {
  'use strict';
  if (!permitted() || location.href !== expected) return 'blocked';
  const state = window[key];
  if (!state || state.doc !== document || state.token !== owner || state.nonce !== nonce) return 'stale';
  if (state.ready) return 'installed';
  const edits = new Map();
  const images = new Map();
  const attributes = new Map();
  const controls = new Map();
  const labels = new WeakSet();
  const imageDefinitions = new Map();
  const pendingImages = new Set();
  let incomingImage = null;
  state.nextImage = () => pendingImages.size ? {nonce, url: pendingImages.values().next().value} : null;
  state.imageChunk = (url, offset, total, chunk) => {
    if (!active || !permitted() || !pendingImages.has(url)) return 'stale';
    if (!Number.isInteger(offset) || !Number.isInteger(total) || total < 1 || total > 12 * 1024 * 1024
        || typeof chunk !== 'string' || chunk.length > 192 * 1024 || offset + chunk.length > total) return 'failed';
    if (offset === 0) incomingImage = {url, total, size: 0, parts: []};
    if (!incomingImage || incomingImage.url !== url || incomingImage.total !== total || incomingImage.size !== offset) return 'failed';
    incomingImage.parts.push(chunk);
    incomingImage.size += chunk.length;
    if (incomingImage.size !== total) return 'accepted';
    imageDefinitions.get(url).dataUrl = 'data:image/png;base64,' + incomingImage.parts.join('');
    incomingImage = null;
    pendingImages.delete(url);
    observer.disconnect();
    try { document.querySelectorAll('img').forEach(image); } finally { observe(); }
    return 'loaded';
  };
  let observer;
  let active = true;
  let resizeFrame = 0;

  function restoreText(node, record) {
    if (node.nodeValue === record.after) node.nodeValue = record.before;
  }

  function restoreImage(img, record) {
    record.layer.remove();
    if (record.opacity && img.style.getPropertyValue('opacity') === '0'
        && img.style.getPropertyPriority('opacity') === 'important') {
      if (record.opacity.value) img.style.setProperty('opacity', record.opacity.value, record.opacity.priority);
      else img.style.removeProperty('opacity');
    }
    if (img.parentNode === record.wrapper && record.wrapper.parentNode) {
      record.wrapper.parentNode.insertBefore(img, record.wrapper);
      if (!record.wrapper.firstChild) record.wrapper.remove();
    }
  }

  function restoreAttribute(node, name, record) {
    if (node.getAttribute(name) !== record.after) return;
    if (record.before === null) node.removeAttribute(name);
    else node.setAttribute(name, record.before);
  }

  function restoreControl(node, record) {
    record.layer.remove();
    for (const [name, before] of record.styles) {
      if (node.style.getPropertyValue(name) !== 'transparent') continue;
      if (before.value) node.style.setProperty(name, before.value, before.priority);
      else node.style.removeProperty(name);
    }
  }

  function stop() {
    if (!active) return;
    active = false;
    if (observer) observer.disconnect();
    if (resizeFrame) cancelAnimationFrame(resizeFrame);
    window.removeEventListener('resize', resize);
    window.removeEventListener('scroll', resize, true);
    window.removeEventListener('popstate', navigation);
    window.removeEventListener('hashchange', navigation);
    document.removeEventListener('load', loaded, true);
    edits.forEach((record, node) => restoreText(node, record));
    edits.clear();
    images.forEach((record, img) => restoreImage(img, record));
    images.clear();
    attributes.forEach((records, node) => records.forEach((record, name) => restoreAttribute(node, name, record)));
    attributes.clear();
    controls.forEach((record, node) => restoreControl(node, record));
    controls.clear();
    state.ready = false;
    pendingImages.clear();
    imageDefinitions.clear();
    incomingImage = null;
    state.nextImage = null;
    state.imageChunk = null;
    state.stop = null;
  }
  state.stop = stop;

  function excluded(node) {
    for (let e = node.nodeType === 1 ? node : node.parentElement; e; e = e.parentElement) {
      if (labels.has(e) || /^(SCRIPT|STYLE|TEXTAREA|INPUT|CODE|PRE|NOSCRIPT|SELECT|OPTION)$/.test(e.tagName)
          || e.isContentEditable || (e.hasAttribute('contenteditable') && e.getAttribute('contenteditable') !== 'false')) return true;
    }
    return false;
  }


  function resize() {
    if (!active || resizeFrame) return;
    resizeFrame = requestAnimationFrame(() => {
      resizeFrame = 0;
      if (!permitted()) return stop();
      controls.forEach((record, node) => fitControl(node, record));
    });
  }

  function navigation() { if (!permitted()) stop(); }
  function loaded(event) {
    if (!active) return;
    if (!permitted()) return stop();
    if (event.target.tagName !== 'IMG') return;
    observer.disconnect();
    try { image(event.target); } catch (_) { stop(); } finally { observe(); }
  }

  let dictionary;
  let templates;
  const TEMPLATE_BUFFER_LIMIT = 4 * 1024 * 1024;
  const TEMPLATE_WORK_LIMIT = 4 * 1024 * 1024;

  function compileTemplate(row) {
    const slots = new Map();
    const slot = /\{([A-Za-z_][A-Za-z0-9_]*)\}/;
    const parts = row.source.split(slot);
    let minimumLength = 0;
    parts.forEach((part, index) => {
      if (index % 2) { slots.set(part, slots.size + 1); minimumLength++; }
      else minimumLength += part.length;
    });
    const target = row.target.split(slot).map((part, index) => index % 2 ? slots.get(part) : part);
    return {parts, minimumLength, target, priority: row.priority || 0};
  }

  function digit(value, index) {
    const code = value.charCodeAt(index);
    return code >= 48 && code <= 57;
  }

  // null means no match; undefined means the shared budget was exhausted.
  function matchTemplate(template, value, budget) {
    const parts = template.parts;
    if (value.length < template.minimumLength) return null;
    const boundaryWork = parts[0].length + parts[parts.length - 1].length;
    if (boundaryWork > budget.work) return undefined;
    budget.work -= boundaryWork;
    if (!value.startsWith(parts[0]) || !value.endsWith(parts[parts.length - 1])) return null;
    const width = value.length + 1, rows = parts.length + 1;
    // Bound every buffer allocated, not only those retained in tails. Reserve scans,
    // greedy capture reconstruction and capture copies before allocating any buffer.
    if (width > Math.floor(budget.bytes / rows)
        || width > Math.floor(budget.work / (2 * parts.length))) return undefined;
    budget.bytes -= rows * width;
    budget.work -= 2 * parts.length * width;
    // Suffix reachability preserves greedy digit captures without regex backtracking,
    // including adjacent slots and literals that themselves start with digits.
    const tails = [];
    let next = new Uint8Array(width);
    next[value.length] = 1;
    for (let i = parts.length - 1; i >= 0; i--) {
      const positions = new Uint8Array(width);
      if (i % 2) {
        tails[(i - 1) / 2] = next;
        for (let at = value.length - 1; at >= 0; at--) {
          if (digit(value, at) && (next[at + 1] || positions[at + 1])) positions[at] = 1;
        }
      } else {
        const literal = parts[i];
        for (let at = 0; at <= value.length - literal.length; at++) {
          if (!next[at + literal.length]) continue;
          // startsWith can compare the entire literal at every reachable position.
          if (literal.length > budget.work) return undefined;
          budget.work -= literal.length;
          if (value.startsWith(literal, at)) positions[at] = 1;
        }
      }
      next = positions;
    }
    if (!next[0]) return null;
    const captures = [value];
    let at = 0;
    for (let i = 0; i < parts.length; i++) {
      if (!(i % 2)) { at += parts[i].length; continue; }
      const start = at, tail = tails[(i - 1) / 2];
      while (at < value.length && digit(value, at)) at++;
      while (at > start && !tail[at]) at--;
      captures.push(value.slice(start, at));
    }
    return captures;
  }

  function translation(value) {
    if (Object.prototype.hasOwnProperty.call(dictionary, value)) return dictionary[value];
    const budget = {bytes: TEMPLATE_BUFFER_LIMIT, work: TEMPLATE_WORK_LIMIT};
    let priority = -Infinity, result = null, conflict = false;
    for (const template of templates) {
      if (template.priority < priority) continue;
      const match = matchTemplate(template, value, budget);
      // An unchecked equal/higher-priority candidate may conflict with any result so far.
      if (match === undefined) return undefined;
      if (!match) continue;
      const target = template.target.map(part => typeof part === 'number' ? match[part] : part).join('');
      if (template.priority > priority) {
        priority = template.priority; result = target; conflict = false;
      } else if (result !== target) conflict = true;
    }
    return conflict ? null : result;
  }
  function text(node) {
    if (excluded(node)) return;
    const before = node.nodeValue;
    if (!before || !before.trim()) return;
    const previous = edits.get(node);
    if (previous && before === previous.after) return;
    if (previous) edits.delete(node);
    if (/^(?:[a-z][a-z0-9+.-]*:|www\.)/i.test(before.trim())) return;
    let after = translation(before);
    if (after === undefined) return;
    if (after === null) {
      const core = before.trim();
      if (core === before) return;
      const replacement = translation(core);
      if (replacement === null || replacement === undefined) return;
      const start = before.indexOf(core);
      after = before.slice(0, start) + replacement + before.slice(start + core.length);
    }
    if (after !== before) {
      edits.set(node, {before, after});
      node.nodeValue = after;
    }
  }

  function fitControl(node, record) {
    if (!node.isConnected || node.value !== record.source) {
      restoreControl(node, record); controls.delete(node); return;
    }
    const rect = node.getBoundingClientRect();
    const visible = node.checkVisibility({checkOpacity: true, checkVisibilityCSS: true});
    const hit = rect.width && rect.height ? document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2) : null;
    record.layer.style.display = visible && hit === node ? 'flex' : 'none';
    record.layer.style.left = rect.left + 'px';
    record.layer.style.top = rect.top + 'px';
    record.layer.style.width = rect.width + 'px';
    record.layer.style.height = rect.height + 'px';
  }

  function ui(node) {
    if (node.closest('script,style,code,pre,[contenteditable]:not([contenteditable="false"])') || labels.has(node)) return;
    const records = attributes.get(node) || new Map();
    const names = node.tagName === 'OPTION' ? ['label', 'title', 'aria-label'] : ['placeholder', 'title', 'aria-label'];
    for (const name of names) {
      let before = node.getAttribute(name);
      const previous = records.get(name);
      if (previous && before === previous.after) {
        if (name !== 'label' || previous.before !== null || node.textContent === previous.source) continue;
        node.removeAttribute(name); before = null;
      }
      records.delete(name);
      const source = name === 'label' && before === null ? node.textContent : before;
      if (source === null) continue;
      const after = translation(source);
      if (after === null || after === undefined) continue;
      if (after === source) continue;
      records.set(name, {before, after, source});
      node.setAttribute(name, after);
    }
    if (records.size) attributes.set(node, records); else attributes.delete(node);
    if (!node.matches('input[type="submit"],input[type="button"],input[type="reset"]')) return;
    const previous = controls.get(node);
    if (previous && previous.source === node.value) return fitControl(node, previous);
    if (previous) { restoreControl(node, previous); controls.delete(node); }
    const source = node.value;
    const target = translation(source);
    if (target === null || target === undefined || target === source) return;
    const computed = getComputedStyle(node);
    const layer = document.createElement('span');
    layer.style.cssText = 'position:fixed;z-index:2147483646;pointer-events:none;align-items:center;justify-content:center;white-space:nowrap;overflow:hidden;';
    layer.style.font = computed.font;
    layer.style.color = computed.color;
    layer.textContent = target;
    labels.add(layer);
    const styles = new Map();
    for (const name of ['color', '-webkit-text-fill-color']) {
      styles.set(name, {value: node.style.getPropertyValue(name), priority: node.style.getPropertyPriority(name)});
      node.style.setProperty(name, 'transparent', 'important');
    }
    document.body.appendChild(layer);
    const record = {source, layer, styles};
    controls.set(node, record);
    fitControl(node, record);
  }

  function image(img) {
    if (images.has(img) || excluded(img) || !img.complete) return;
    const definition = imageDefinitions.get(img.currentSrc || img.src);
    if (!definition) return;
    const rect = img.getBoundingClientRect();
    if (!rect.width || !rect.height || !img.parentNode) return;
    if (img.naturalWidth !== definition.width || img.naturalHeight !== definition.height) return;
    if (!definition.dataUrl) {
      pendingImages.add(img.currentSrc || img.src);
      return;
    }
    const wrapper = document.createElement('span');
    const layer = document.createElement('span');
    wrapper.style.cssText = 'display:inline-block;position:relative;vertical-align:middle;max-width:100%;line-height:0;';
    wrapper.style.width = rect.width + 'px';
    layer.style.cssText = 'position:absolute;inset:0;pointer-events:none;';
    labels.add(layer);
    const artwork = document.createElement('img');
    artwork.alt = '';
    artwork.setAttribute('aria-hidden', 'true');
    artwork.style.cssText = 'display:block;width:100%;height:100%;max-width:none;pointer-events:none;';
    artwork.src = definition.dataUrl;
    layer.appendChild(artwork);
    labels.add(artwork);
    layer.style.opacity = getComputedStyle(img).opacity;
    const record = {wrapper, layer, opacity: {
      value: img.style.getPropertyValue('opacity'), priority: img.style.getPropertyPriority('opacity')
    }};
    img.style.setProperty('opacity', '0', 'important');
    img.parentNode.insertBefore(wrapper, img);
    wrapper.appendChild(img);
    wrapper.appendChild(layer);
    images.set(img, record);
  }

  function walk(node) {
    if (node.nodeType === 3) return text(node);
    if (node.nodeType !== 1 || labels.has(node)) return;
    const selector = '[placeholder],[title],[aria-label],option,input[type="submit"],input[type="button"],input[type="reset"]';
    if (node.matches(selector)) ui(node);
    node.querySelectorAll(selector).forEach(ui);
    if (excluded(node)) return;
    const walker = document.createTreeWalker(node, NodeFilter.SHOW_TEXT);
    const texts = [];
    for (let item; (item = walker.nextNode());) texts.push(item);
    texts.forEach(text);
    const foundImages = Array.from(node.querySelectorAll('img'));
    if (node.tagName === 'IMG') foundImages.unshift(node);
    foundImages.forEach(image);
  }

  function observe() {
    if (active) observer.observe(document.documentElement, {subtree: true, childList: true,
      characterData: true, attributes: true,
      attributeFilter: ['alt', 'src', 'srcset', 'contenteditable', 'placeholder', 'title', 'aria-label', 'label', 'value']});
  }

  try {
    dictionary = JSON.parse(dictionaryJson);
    templates = JSON.parse(templatesJson).map(compileTemplate);
    for (const definition of JSON.parse(imagesJson)) {
      if (imageDefinitions.has(definition.imgUrl)
          && JSON.stringify(imageDefinitions.get(definition.imgUrl)) !== JSON.stringify(definition)) {
        imageDefinitions.set(definition.imgUrl, null);
      } else if (!imageDefinitions.has(definition.imgUrl)) {
        imageDefinitions.set(definition.imgUrl, definition);
      }
    }
    observer = new MutationObserver(records => {
      if (!active) return;
      if (!permitted()) return stop();
      observer.disconnect();
      try {
        for (const record of records) {
          if (record.type === 'characterData') {
            text(record.target);
            if (record.target.parentElement && record.target.parentElement.tagName === 'OPTION') ui(record.target.parentElement);
          }
          else if (record.type === 'attributes') {
            if (images.has(record.target)) {
              restoreImage(record.target, images.get(record.target));
              images.delete(record.target);
            }
            walk(record.target);
          } else record.addedNodes.forEach(walk);
        }
        edits.forEach((record, node) => {
          if (!node.isConnected || excluded(node)) { restoreText(node, record); edits.delete(node); }
        });
        images.forEach((record, img) => {
          if (!img.isConnected || excluded(img)) { restoreImage(img, record); images.delete(img); }
        });
        attributes.forEach((records, node) => {
          if (!node.isConnected) {
            records.forEach((record, name) => restoreAttribute(node, name, record));
            attributes.delete(node);
          }
        });
        controls.forEach((record, node) => fitControl(node, record));
      } catch (_) { stop(); } finally { observe(); }
    });
    if (!document.documentElement) { stop(); return 'not-ready'; }
    walk(document.documentElement);
    observe();
    window.addEventListener('resize', resize);
    window.addEventListener('scroll', resize, true);
    window.addEventListener('popstate', navigation);
    window.addEventListener('hashchange', navigation);
    document.addEventListener('load', loaded, true);
    state.ready = true;
    return 'installed';
  } catch (_) {
    stop();
    return 'failed';
  }
}
