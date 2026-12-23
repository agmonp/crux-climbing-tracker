'use strict';
const $ = id => document.getElementById(id);
const NS = 'http://www.w3.org/2000/svg';
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
const HOLD = {red:'#ee3f33',orange:'#f58b1f',yellow:'#ffd21f',green:'#37a852',cyan:'#35bccb',blue:'#2f86e8',purple:'#9a6be0',pink:'#f36aa9'};
const ROOT = new URL('.', document.currentScript.src).href; // the English page sits one folder down
const T = document.documentElement.lang === 'en' ? {
  colors: {red:'red',orange:'orange',yellow:'yellow',green:'green',cyan:'light blue',blue:'blue',purple:'purple',pink:'pink'},
  state: {M:'Moving',S:'Still',U:'No data'},
  seconds: 'seconds', play: 'Play', pause: 'Pause', copied: 'Copied', copy: 'Copy', copyFailed: 'Select and copy by hand',
  failed: 'The data did not load. Refresh the page.',
  route: color => `Route color according to CRUX: ${color}.`,
  oneColor: n => `CRUX found ${n} touches, all on red, but only on two different holds. So it does not name the route color.`,
  manyColors: n => `CRUX found ${n} touches in several colors, so it does not name the route color.`,
  rises: n => `${n} rises of the hips. In all of them the knees opened more than the elbows closed.`,
  rise: (t, knees, elbows) => `${t}s: knees ${knees}°, elbows ${elbows}°`,
} : {
  colors: {red:'אדום',orange:'כתום',yellow:'צהוב',green:'ירוק',cyan:'תכלת',blue:'כחול',purple:'סגול',pink:'ורוד'},
  state: {M:'תנועה',S:'עצירה',U:'לא נמדד'},
  seconds: 'שניות', play: 'נגן', pause: 'השהה', copied: 'הועתק', copy: 'העתקה', copyFailed: 'סמנו והעתיקו ידנית',
  failed: 'הנתונים לא נטענו. רעננו את העמוד.',
  route: color => `צבע המסלול לפי CRUX: ${color}.`,
  oneColor: n => `CRUX זיהתה ${n} מגעים, כולם באדום, אבל רק על שתי אחיזות שונות. לכן היא לא קובעת את צבע המסלול.`,
  manyColors: n => `CRUX זיהתה ${n} מגעים בכמה צבעים, ולכן היא לא קובעת את צבע המסלול.`,
  rises: n => `${n} עליות של האגן. בכולן הברכיים נפתחו יותר משהמרפקים נסגרו.`,
  rise: (t, knees, elbows) => `${t}s: ברכיים ${knees}°, מרפקים ${elbows}°`,
};
// MediaPipe landmark ids
const BONES = [[11,12],[11,23],[12,24],[23,24],[11,13],[13,15],[15,19],[12,14],[14,16],[16,20],[23,25],[25,27],[27,31],[27,29],[29,31],[24,26],[26,28],[28,32],[28,30],[30,32]];
const JOINTS = [11,12,13,14,15,16,23,24,25,26,27,28];
const cache = {};
const layers = {pose:true, trail:true, holds:true};
const video = $('clip'), canvas = $('overlay'), ctx = canvas.getContext('2d'), chart = $('chart');
let data = null, clip = 'dyno', frame = 0, wanted = false, peak = 1;

const load = name => cache[name] ??= fetch(`${ROOT}data/${name}.json`).then(r => {
  if (!r.ok) throw new Error(r.status);
  return r.json();
});
function svg(tag, attrs, text) {
  const e = document.createElementNS(NS, tag);
  for (const k in attrs) e.setAttribute(k, attrs[k]);
  if (text) e.textContent = text;
  return e;
}

/* Hero: the measured pelvis path, drawn at the speed it happened. */
load('dyno').then(d => {
  const last = Math.round(1.9*d.fps), art = $('hero-line');
  const at = i => [d.com[i][0]*1080, d.com[i][1]*1920];
  let path = '';
  for (let i = 0; i <= last; i++) if (d.com[i]) path += (path ? 'L' : 'M') + at(i).map(n => n.toFixed(1)).join(',');
  const lines = ['under','over'].map(c => svg('path', {class:c, d:path}));
  art.append(...lines);
  const dots = [.4,.8,1.25,1.9].map(t => {
    const [x, y] = at(Math.round(t*d.fps)), g = svg('g', {});
    g.append(svg('circle', {cx:x, cy:y, r:14}), svg('text', {x:x+22, y:t === .4 ? y-24 : y+44}, `${t}s`));
    art.append(g);
    return [t, g];
  });
  if (calm || !lines[0].animate) return;
  const length = lines[0].getTotalLength();
  for (const l of lines) {
    l.style.strokeDasharray = length;
    l.animate([{strokeDashoffset:length},{strokeDashoffset:0}], {duration:1900, delay:350, fill:'backwards'});
  }
  for (const [t, g] of dots) g.animate([{opacity:0},{opacity:1}], {duration:160, delay:350+t*1000, fill:'backwards'});
}).catch(() => {});

function stroke(points, style, width) {
  ctx.strokeStyle = style; ctx.lineWidth = width;
  ctx.beginPath(); points(); ctx.stroke();
}
function draw() {
  if (!data) return;
  const box = canvas.getBoundingClientRect(), dpr = Math.min(devicePixelRatio || 1, 2);
  const w = Math.round(box.width*dpr), h = Math.round(box.height*dpr), u = w/420, t = frame/data.fps;
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  ctx.clearRect(0, 0, w, h);
  ctx.lineCap = ctx.lineJoin = 'round';
  if (layers.trail) {
    const trail = () => {
      let pen = false;
      for (let i = Math.max(0, frame-Math.round(4*data.fps)); i <= frame; i++) {
        const c = data.com[i];
        if (!c) { pen = false; continue; }
        ctx[pen ? 'lineTo' : 'moveTo'](c[0]*w, c[1]*h); pen = true;
      }
    };
    stroke(trail, '#1b2220aa', 8*u); stroke(trail, '#ffc914', 4.5*u);
  }
  const pose = data.pose[frame];
  if (layers.pose && pose?.length) {
    const at = {};
    data.idx.forEach((id, i) => { if (pose[i][2]) at[id] = [pose[i][0]*w, pose[i][1]*h]; });
    const bones = () => { for (const [a, b] of BONES) if (at[a] && at[b]) { ctx.moveTo(...at[a]); ctx.lineTo(...at[b]); } };
    stroke(bones, '#1b2220b0', 7*u); stroke(bones, '#fff', 3.4*u);
    ctx.fillStyle = '#9ed62b';
    for (const id of JOINTS) if (at[id]) { ctx.beginPath(); ctx.arc(...at[id], 4.6*u, 0, 7); ctx.fill(); }
  }
  const hip = data.com[frame];
  if (layers.trail && hip) {
    ctx.beginPath(); ctx.arc(hip[0]*w, hip[1]*h, 8*u, 0, 7);
    ctx.fillStyle = '#ffc914'; ctx.fill(); ctx.lineWidth = 3*u; ctx.strokeStyle = '#1b2220'; ctx.stroke();
  }
  if (layers.holds) for (const c of data.contacts) {
    const age = t-c.t;
    if (age < 0 || age > 1.6) continue;
    const ring = () => ctx.arc(c.x*w, c.y*h, (26+Math.max(0, .2-age)*60)*u, 0, 7);
    ctx.globalAlpha = Math.min(1, (1.6-age)*2);
    stroke(ring, '#1b2220', 9*u); stroke(ring, HOLD[c.color], 5.5*u);
    ctx.globalAlpha = 1;
  }
  const s = data.state[frame], state = $('l-state');
  if (state.className !== s) { state.className = s; state.textContent = T.state[s]; }
  $('l-time').textContent = t.toFixed(1);
  $('l-bar').style.width = `${100*(data.speed[frame] ?? 0)/peak}%`;
  const head = chart.querySelector('.head'), x = 640*frame/(data.com.length-1);
  head.setAttribute('x1', x); head.setAttribute('x2', x);
  chart.setAttribute('aria-valuenow', t.toFixed(1));
  chart.setAttribute('aria-valuetext', `${t.toFixed(1)} ${T.seconds}, ${T.state[s]}`);
}
function setFrame(time) {
  frame = Math.max(0, Math.min(data.com.length-1, Math.round(time*data.fps)));
  draw();
}
if ('requestVideoFrameCallback' in HTMLVideoElement.prototype) {
  const tick = (_, meta) => { if (data) setFrame(meta.mediaTime); video.requestVideoFrameCallback(tick); };
  video.requestVideoFrameCallback(tick);
} else {
  const tick = () => { if (data && !video.paused) setFrame(video.currentTime); requestAnimationFrame(tick); };
  tick();
}

function drawChart() {
  const n = data.com.length, H = 176;
  peak = Math.max(...data.speed.filter(v => v != null))*1.08;
  let line = '', area = '', run = [];
  const flush = () => {
    if (run.length > 1) {
      const points = run.map(p => p.join(',')).join('L');
      line += `M${points}`;
      area += `M${run[0][0]},${H}L${points}L${run.at(-1)[0]},${H}Z`;
    }
    run = [];
  };
  data.speed.forEach((v, i) => {
    if (v == null) flush();
    else run.push([(640*i/(n-1)).toFixed(1), (H-v/peak*(H-8)).toFixed(1)]);
  });
  flush();
  chart.replaceChildren(svg('path', {class:'area', d:area}), svg('line', {class:'base', x1:0, x2:640, y1:H, y2:H}),
    svg('path', {class:'line', d:line}), svg('line', {class:'head', x1:0, x2:0, y1:0, y2:190}));
  chart.setAttribute('aria-valuemax', data.duration.toFixed(1));
  $('marks').replaceChildren(...data.contacts.map(c => {
    const m = document.createElement('i');
    m.style.left = `${100*c.t/data.duration}%`; m.style.background = HOLD[c.color];
    if (c.limb > 16) m.className = 'foot';
    return m;
  }));
  const route = data.summary.route, count = data.contacts.length;
  $('verdict').textContent = route.color ? T.route(T.colors[route.color])
    : clip === 'dyno' ? T.oneColor(count) : T.manyColors(count);
}
async function choose(name) {
  clip = name;
  document.querySelectorAll('[data-clip]').forEach(b => b.setAttribute('aria-pressed', b.dataset.clip === name));
  const next = await load(name);
  if (clip !== name) return;
  video.parentElement.className = `stage ${name === 'wall' ? 'r34' : 'r916'}`;
  video.poster = `${ROOT}img/${name}-poster.webp`; video.src = `${ROOT}img/${name}.mp4`;
  data = next; frame = 0;
  drawChart(); draw();
  if (wanted) video.play().catch(() => {});
}
const failed = () => { $('verdict').textContent = T.failed; };
document.querySelectorAll('[data-clip]').forEach(b => { b.onclick = () => choose(b.dataset.clip).catch(failed); });
document.querySelectorAll('[data-layer]').forEach(b => { b.onclick = () => {
  layers[b.dataset.layer] = !layers[b.dataset.layer];
  b.setAttribute('aria-pressed', layers[b.dataset.layer]);
  draw();
}; });
$('play').onclick = () => {
  wanted = video.paused;
  if (wanted) video.play().catch(() => {}); else video.pause();
};
video.onplay = video.onpause = () => {
  $('play').classList.toggle('on', !video.paused);
  $('play').setAttribute('aria-label', video.paused ? T.play : T.pause);
};
new ResizeObserver(draw).observe(canvas);

function seek(time) {
  const t = Math.max(0, Math.min(data.duration-.05, time));
  wanted = false; video.pause();
  video.currentTime = t; setFrame(t);
}
let dragging = false;
const fromPointer = e => { const r = chart.getBoundingClientRect(); seek((e.clientX-r.left)/r.width*data.duration); };
chart.onpointerdown = e => { if (!data) return; dragging = true; chart.setPointerCapture(e.pointerId); fromPointer(e); };
chart.onpointermove = e => { if (dragging) fromPointer(e); };
chart.onpointerup = chart.onpointercancel = () => { dragging = false; };
chart.onkeydown = e => {
  const step = {ArrowRight:.1, ArrowUp:.1, ArrowLeft:-.1, ArrowDown:-.1, PageUp:1, PageDown:-1}[e.key];
  if (!data || !step) return;
  e.preventDefault(); seek(frame/data.fps+step);
};

/* The clip loads only when the section is reached, and rests when it is not on screen. */
let started = false;
new IntersectionObserver(([entry]) => {
  if (!entry.isIntersecting) { if (!video.paused) video.pause(); return; }
  if (!started) { started = true; wanted = !calm; choose('dyno').catch(failed); }
  else if (wanted) video.play().catch(() => {});
}, {threshold:.1}).observe($('try'));

/* Knees against elbows, one pair per upward phase. */
load('wall').then(d => {
  const box = $('drive-chart'), phases = d.summary.technique.phase_details;
  const max = Math.max(...phases.flatMap(p => [p.leg_extension_deg, p.arm_flexion_deg]));
  const bar = (value, name) => { const i = document.createElement('i'); i.className = name; i.style.height = `${100*value/max}%`; return i; };
  box.setAttribute('role', 'img');
  box.setAttribute('aria-label', T.rises(phases.length));
  box.append(...phases.map(p => {
    const group = document.createElement('div');
    group.title = T.rise(p.start_s.toFixed(1), Math.round(p.leg_extension_deg), Math.round(p.arm_flexion_deg));
    group.append(bar(p.leg_extension_deg, 'leg'), bar(p.arm_flexion_deg, 'arm'));
    if (p.leg_extension_deg === max) { const s = document.createElement('small'); s.textContent = `${Math.round(max)}°`; group.append(s); }
    return group;
  }));
}).catch(() => {});

document.querySelector('.copy').onclick = async e => {
  const button = e.currentTarget;
  try { await navigator.clipboard.writeText(document.querySelector('.code code').textContent); button.textContent = T.copied; }
  catch { button.textContent = T.copyFailed; }
  setTimeout(() => { button.textContent = T.copy; }, 2000);
};

/* The picked language is remembered, so the first page does not switch it back. */
document.querySelector('.lang').onclick = e => { try { localStorage.setItem('crux-lang', e.currentTarget.lang); } catch {} };
