// Draws the generated models the way the client does: element faces and UVs, display transforms, the head layer's
// 0.625 scale, the item display's 180 degree turn, and the client's two-lamp item shading.
import * as THREE from 'three';
const V = (x, y, z) => new THREE.Vector3(x, y, z), D = Math.PI / 180;
const L0 = V(.2, 1, -.7).normalize(), L1 = V(-.2, 1, .7).normalize();
let DATA, TEX, SKIN;
const load = src => new Promise(ok => new THREE.TextureLoader().load(src, t => { t.magFilter = t.minFilter = THREE.NearestFilter; t.generateMipmaps = false; t.flipY = false; t.colorSpace = THREE.SRGBColorSpace; ok(t); }));

const shader = map => new THREE.ShaderMaterial({ side: THREE.DoubleSide, uniforms: { map: { value: map }, night: { value: 0 } },
  vertexShader: `attribute vec2 fuv; attribute float glow; varying vec2 v; varying float s; varying float gl;
    void main(){ v=fuv; gl=glow; vec3 n=normalize(mat3(modelMatrix)*normal);
    s=min(1., .4+.6*(max(0.,dot(n,vec3(${L0.toArray()})))+max(0.,dot(n,vec3(${L1.toArray()}))))); gl=glow; gl_Position=projectionMatrix*viewMatrix*modelMatrix*vec4(position,1.); }`,
  fragmentShader: `uniform sampler2D map; uniform float night; varying vec2 v; varying float s; varying float gl;
    void main(){ vec4 c=texture2D(map,v); if(c.a<.1) discard; c=vec4(pow(c.rgb,vec3(1./2.2)),1.); float l=mix(1.,mix(.3,1.,gl),night); gl_FragColor=vec4(c.rgb*s*l,1.); }` });

const CORNERS = { // top-left, top-right, bottom-right, bottom-left seen from outside; 0 = from, 1 = to
  north: [[1, 1, 0], [0, 1, 0], [0, 0, 0], [1, 0, 0]], south: [[0, 1, 1], [1, 1, 1], [1, 0, 1], [0, 0, 1]], west: [[0, 1, 0], [0, 1, 1], [0, 0, 1], [0, 0, 0]],
  east: [[1, 1, 1], [1, 1, 0], [1, 0, 0], [1, 0, 1]], up: [[0, 1, 0], [1, 1, 0], [1, 1, 1], [0, 1, 1]], down: [[0, 0, 1], [1, 0, 1], [1, 0, 0], [0, 0, 0]] };
const N = { north: [0, 0, -1], south: [0, 0, 1], west: [-1, 0, 0], east: [1, 0, 0], up: [0, 1, 0], down: [0, -1, 0] };
function geo(elements) {
  const p = [], n = [], u = [], g = [], ix = [];
  for (const e of elements) for (const [f, face] of Object.entries(e.faces)) {
    const b = p.length / 3, [u0, v0, u1, v1] = face.uv.map(x => x / 16), q = new THREE.Quaternion(), o = e.rotation ? V(...e.rotation.origin) : null;
    if (o) q.setFromAxisAngle(V(+(e.rotation.axis === 'x'), +(e.rotation.axis === 'y'), +(e.rotation.axis === 'z')), e.rotation.angle * D);
    CORNERS[f].forEach((c, i) => {
      const w = V(...c.map((k, a) => (k ? e.to : e.from)[a])); if (o) w.sub(o).applyQuaternion(q).add(o);
      p.push((w.x - 8) / 16, (w.y - 8) / 16, (w.z - 8) / 16); const m = V(...N[f]).applyQuaternion(q); n.push(m.x, m.y, m.z);
      u.push(i === 1 || i === 2 ? u1 : u0, i > 1 ? v1 : v0); g.push((e.light_emission || 0) / 15);
    });
    ix.push(b, b + 2, b + 1, b, b + 3, b + 2);
  }
  const G = new THREE.BufferGeometry(); G.setAttribute('position', new THREE.Float32BufferAttribute(p, 3)); G.setAttribute('normal', new THREE.Float32BufferAttribute(n, 3));
  G.setAttribute('fuv', new THREE.Float32BufferAttribute(u, 2)); G.setAttribute('glow', new THREE.Float32BufferAttribute(g, 1)); G.setIndex(ix); return G;
}
// Model with one of its display transforms: T * Rxyz * S, as ItemTransform.apply does
function item(name, ctx, mat) {
  const m = new THREE.Mesh(geo(DATA.models[name].elements), mat), d = (DATA.models[name].display || {})[ctx];
  if (d) { m.position.set(...d.translation.map(v => v / 16)); m.rotation.set(...d.rotation.map(v => v * D), 'XYZ'); m.scale.set(...d.scale); }
  const g = new THREE.Group(); g.add(m); return g;
}
// Skin boxes in player pixels, front towards -z like the models
function skinBox(x, y, z, w, h, d, tu, tv, grow = 0) {
  const f = { north: [d, d, w, h], south: [2 * d + w, d, w, h], east: [0, d, d, h], west: [d + w, d, d, h], up: [d, 0, w, d], down: [d + w, 0, w, d] };
  const faces = {}; for (const k in f) { const [a, b, c, e] = f[k]; faces[k] = { uv: [(tu + a) / 4, (tv + b) / 4, (tu + a + c) / 4, (tv + b + e) / 4] }; }
  if (faces.up) { const q = faces.up.uv; faces.up.uv = [q[2], q[3], q[0], q[1]]; }
  return { from: [x - w / 2 - grow + 8, y - grow + 8, z - d / 2 - grow + 8], to: [x + w / 2 + grow + 8, y + h + grow + 8, z + d / 2 + grow + 8], faces };
}
function player(mat) { // origin at the neck
  const e = [skinBox(0, 0, 0, 8, 8, 8, 0, 0), skinBox(0, 0, 0, 8, 8, 8, 32, 0, .5), skinBox(0, -12, 0, 8, 12, 4, 16, 16), skinBox(0, -12, 0, 8, 12, 4, 16, 32, .25),
    skinBox(6, -12, 0, 4, 12, 4, 40, 16), skinBox(6, -12, 0, 4, 12, 4, 40, 32, .25), skinBox(-6, -12, 0, 4, 12, 4, 32, 48), skinBox(-6, -12, 0, 4, 12, 4, 48, 48, .25)];
  return new THREE.Mesh(geo(e), mat);
}
function withHat(name, mats) {
  const g = new THREE.Group(); g.add(player(mats.skin));
  const h = item('hat/' + name, 'head', mats.pack); h.position.y = 4 / 16; h.scale.setScalar(.625 * 1.6 / 1.6); g.add(h); return g;
}
// Pet from pets.json. The client turns display items by 180 degrees inside the transformation, so front (-z) ends up at +z.
function pet(name, mats, t, walk) {
  const p = DATA.pets[name], g = new THREE.Group();
  for (const part of p.parts) {
    const inner = item(`pet/${name}_${part.id}`, 'none', mats.pack); inner.rotation.y = Math.PI;
    const j = new THREE.Group(); j.add(inner); const [x, y, z] = part.pivot; j.position.set(-x / 16, y / 16, -z / 16);
    const s = Math.sin(t), r = part.role;
    if (r === 'leg_a') j.rotation.x = walk * s * p.swing; if (r === 'leg_b') j.rotation.x = -walk * s * p.swing;
    if (r === 'tail') j.rotation.y = Math.sin(t * 1.3 + 1) * (p.hover ? .22 : .4); if (r === 'head') { j.rotation.x = -walk * .08; j.rotation.y = .12 * (1 - walk); }
    if (r === 'wing_l') j.rotation.z = p.hover ? .1 - walk * .65 * Math.sin(t) : -(.12 + walk * .45); if (r === 'wing_r') j.rotation.z = p.hover ? -.1 + walk * .65 * Math.sin(t) : .12 + walk * .45;
    if (r === 'arm_l') j.rotation.x = -.15 + walk * s * .5; if (r === 'arm_r') j.rotation.x = -.15 - walk * s * .5; if (r === 'spin') j.rotation.y = t * 2;
    g.add(j);
  }
  return g;
}
const canvas = document.createElement('canvas'); let R;
async function setup(data) {
  DATA = data; TEX = await load(data.texture); SKIN = await load(data.skin);
  R = new THREE.WebGLRenderer({ canvas, alpha: true, antialias: true, preserveDrawingBuffer: true }); R.outputColorSpace = THREE.LinearSRGBColorSpace;
}
function shot({ kind, name, w, h, yaw = 25, pitch = 12, span, cy = 0, t = 1.5, walk = 0, night = 0, bg = null }) {
  const mats = { pack: shader(TEX), skin: shader(SKIN) }; mats.pack.uniforms.night.value = mats.skin.uniforms.night.value = night;
  const s = new THREE.Scene(); let o, cam;
  if (kind === 'icon') { o = item(name, 'gui', mats.pack); cam = new THREE.OrthographicCamera(-.5, .5, .5, -.5, .01, 20); cam.position.set(0, 0, 8); s.add(o); }
  else {
    o = kind === 'hat' ? withHat(name, mats) : pet(name, mats, t, walk); const g = new THREE.Group(); g.add(o); if (kind === 'hat') o.rotation.y = Math.PI; g.rotation.y = yaw * D; s.add(g);
    cam = new THREE.PerspectiveCamera(22, w / h, .1, 60); const d = span / 2 / Math.tan(11 * D); cam.position.set(0, cy + Math.sin(pitch * D) * d, Math.cos(pitch * D) * d); cam.lookAt(0, cy, 0);
  }
  R.setPixelRatio(1); R.setSize(w * 2, h * 2, false); R.setClearColor(bg || 0x000000, bg ? 1 : 0); R.render(s, cam);
  const c = document.createElement('canvas'); c.width = w; c.height = h; const g2 = c.getContext('2d'); g2.imageSmoothingQuality = 'high'; g2.drawImage(canvas, 0, 0, w, h); return c.toDataURL();
}
window.view = { setup, shot, texture: async src => { TEX.dispose(); TEX = await load(src); } };
