// Motor de la simulación 3D del peligro. Es el port a módulo de la página de referencia
// docs/prototipo-simulacion/index.html (misma lógica, sin tocar el DOM).
// Entrada: una escena del contrato v1.3 (GET /api/escenas/{id}). Un maniquí virtual (no hay persona real)
// pasa por el peligro detectado sobre la foto censurada. Es ilustrativo: no predice lesiones ni probabilidades.
import * as THREE from 'three';
import CANNON from 'cannon';

export const DIRECCIONES = { der: 'la derecha', izq: 'la izquierda', fondo: 'el fondo', cam: 'la cámara' };
export const NOMBRE = { silla: 'silla', escalera: 'escalera', marca: 'peligro detectado' };
export const OPCIONES_INICIALES = { dir: 'der', tipo: 'silla', vel: 1, ang: 0, cam: 1.2, far: 7, malla: false };

// Constantes de la animación (en la referencia estaban sueltas).
const HFOV_GRADOS = 70;          // campo de visión horizontal supuesto de la cámara
const V_CAMINA = 1.3;            // m/s del maniquí
const X0 = -3.2;                 // punto de partida del maniquí (m, respecto del peligro)
const PASO = 1.45;               // largo del paso (m)
const PROF_CERCA = 1.2;          // m, profundidad del valor 1 del mapa de profundidad
const NX = 191, NY = 107;        // resolución de la malla del fondo

const V = (x, y, z) => new THREE.Vector3(x, y, z);

export function crearSimulacion(canvas, J, opciones, ui = {}) {
  const o = { ...OPCIONES_INICIALES, ...opciones };
  const W = J.ancho, H = J.alto;
  const objetos = (J.peligros || []).map(p => ({ clase: p.codigo === 'silla' ? 'chair' : 'ladder', conf: p.confianza, caja: p.caja }));
  const F = (W / 2) / Math.tan(HFOV_GRADOS * Math.PI / 360);
  const c = canvas;
  let vivo = true, raf = 0;

  const renderer = new THREE.WebGLRenderer({ canvas: c, antialias: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.shadowMap.enabled = true; renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  const scene = new THREE.Scene();
  const cam = new THREE.PerspectiveCamera(2 * Math.atan((H / 2) / F) * 180 / Math.PI, W / H, 0.02, 300);
  const resize = () => { if (c.clientWidth) renderer.setSize(c.clientWidth, c.clientWidth * H / W, false); };
  const observador = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(resize) : null;
  if (observador) observador.observe(c); else window.addEventListener('resize', resize);
  resize();

  scene.add(new THREE.HemisphereLight(0xffffff, 0x77778a, 0.95));
  const sol = new THREE.DirectionalLight(0xffffff, 0.75);
  sol.castShadow = true; sol.shadow.mapSize.set(2048, 2048); sol.shadow.bias = -0.0006; sol.shadow.radius = 3;
  scene.add(sol); scene.add(sol.target);

  let disp = null, DW = 0, DH = 0, texture = null;
  const img = new Image(), dimg = new Image();
  let pendientes = 2;
  const listo = () => { if (vivo && --pendientes === 0) { build(); raf = requestAnimationFrame(frame); } };
  const fallo = () => ui.onError && ui.onError(new Error('No se pudieron leer las imágenes de la escena.'));
  img.onerror = fallo; dimg.onerror = fallo;
  img.onload = () => { texture = new THREE.Texture(img); texture.needsUpdate = true; listo(); };
  dimg.onload = () => {
    const cv = document.createElement('canvas'); cv.width = DW = dimg.width; cv.height = DH = dimg.height;
    const g = cv.getContext('2d'); g.drawImage(dimg, 0, 0);
    const px = g.getImageData(0, 0, DW, DH).data; disp = new Float32Array(DW * DH);
    for (let i = 0; i < disp.length; i++) disp[i] = px[i * 4] / 255;
    listo();
  };
  img.src = 'data:image/jpeg;base64,' + J.fondo_jpg;
  dimg.src = 'data:image/png;base64,' + J.profundidad_png;

  let geoBase = null, mesh = null, ocl = null, plane = null, obstaculoPix = null, sim = null;
  const profundidad = d => 1 / (d * (1 / PROF_CERCA - 1 / o.far) + 1 / o.far);
  const rayo = (u, v) => V((u - W / 2) / F, -(v - H / 2) / F, -1);
  const sobrePlano = dir => { const t = plane.n.dot(plane.p0) / plane.n.dot(dir); return t > 0 ? dir.clone().multiplyScalar(t) : null; };

  // Suelo: RANSAC con semilla fija para que el resultado se repita.
  let semilla = 12345;
  const alea = () => { semilla = (semilla + 0x6D2B79F5) | 0; let t = Math.imul(semilla ^ (semilla >>> 15), 1 | semilla); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  function ajustarUno(pts) {
    let mejor = null, nIn = -1;
    const zs = pts.map(p => -p.z).sort((a, b) => a - b), tol = 0.03 * zs[zs.length >> 1];
    for (let k = 0; k < 400; k++) {
      const a = pts[alea() * pts.length | 0], b = pts[alea() * pts.length | 0], d = pts[alea() * pts.length | 0];
      const n = b.clone().sub(a).cross(d.clone().sub(a));
      if (n.lengthSq() < 1e-9) continue; n.normalize(); if (n.y < 0) n.negate();
      if (n.y < 0.85) continue;
      let cuenta = 0; for (const p of pts) if (Math.abs(n.dot(p.clone().sub(a))) < tol) cuenta++;
      if (cuenta > nIn) { nIn = cuenta; mejor = { n, p0: a.clone() }; }
    }
    if (!mejor) mejor = { n: V(0, 1, 0), p0: V(0, -1.5, -3) };
    mejor.inliers = nIn / pts.length; mejor.tol = tol; return mejor;
  }
  function ajustarSuelo(pts) {
    semilla = 12345;
    const total = pts.length, cand = []; let resto = pts.slice();
    for (let r = 0; r < 3 && resto.length > total * 0.1; r++) {
      const p = ajustarUno(resto);
      if (p.inliers * resto.length < total * 0.12) break;
      p.fraccion = p.inliers * resto.length / total; p.nivel = p.n.dot(p.p0); cand.push(p);
      resto = resto.filter(q => Math.abs(p.n.dot(q.clone().sub(p.p0))) >= p.tol);
    }
    if (!cand.length) return ajustarUno(pts);
    cand.sort((a, b) => a.nivel - b.nivel);
    const e = cand[0]; e.inliers = e.fraccion; e.candidatos = cand.length; return e;
  }

  function build() {
    if (!vivo) return;
    if (mesh) { scene.remove(mesh); mesh.geometry.dispose(); mesh.material.dispose(); }
    const pos = new Float32Array((NX + 1) * (NY + 1) * 3), uv = new Float32Array((NX + 1) * (NY + 1) * 2), dd = new Float32Array((NX + 1) * (NY + 1));
    const suelo = [];
    for (let j = 0; j <= NY; j++) for (let i = 0; i <= NX; i++) {
      const k = j * (NX + 1) + i, uu = i / NX, vv = j / NY;
      const d = profundidad(disp[Math.round(vv * (DH - 1)) * DW + Math.round(uu * (DW - 1))]); dd[k] = d;
      const p = rayo(uu * W, vv * H).multiplyScalar(d); pos.set([p.x, p.y, p.z], k * 3); uv.set([uu, 1 - vv], k * 2);
      if (vv > 0.5 && (i + j) % 3 === 0) suelo.push(p);
    }
    const idx = [];
    const corte = (a, b, c2) => { const mx = Math.max(dd[a], dd[b], dd[c2]), mn = Math.min(dd[a], dd[b], dd[c2]); return (mx - mn) / mn > 0.3; };
    for (let j = 0; j < NY; j++) for (let i = 0; i < NX; i++) {
      const a = j * (NX + 1) + i, b = a + 1, d = a + NX + 1, e = d + 1;
      if (!corte(a, b, d)) idx.push(a, d, b);
      if (!corte(b, d, e)) idx.push(b, d, e);
    }
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3)); geo.setAttribute('uv', new THREE.BufferAttribute(uv, 2)); geo.setIndex(idx);
    mesh = new THREE.Mesh(geo, new THREE.MeshBasicMaterial({ map: texture, side: THREE.DoubleSide, depthWrite: false, wireframe: o.malla }));
    mesh.renderOrder = -2; scene.add(mesh);
    geoBase = geo;
    plane = ajustarSuelo(suelo);
    armar();
  }

  const MAT = {
    piel: new THREE.MeshStandardMaterial({ color: 0xe6e2da, roughness: 0.85 }),
    chaleco: new THREE.MeshStandardMaterial({ color: 0xf2a900, roughness: 0.8 }),
    pant: new THREE.MeshStandardMaterial({ color: 0x37424f, roughness: 0.9 }),
    casco: new THREE.MeshStandardMaterial({ color: 0xffd23f, roughness: 0.45 }),
    bota: new THREE.MeshStandardMaterial({ color: 0x1d1d1d, roughness: 0.9 })
  };
  const seg = (geo, mat) => { const m = new THREE.Mesh(geo, mat); m.castShadow = true; return m; };
  const cyl = (r1, r2, h) => new THREE.CylinderGeometry(r1, r2, h, 14);
  const redond = (m, r) => { [-1, 1].forEach(s => { const b = new THREE.Mesh(new THREE.SphereGeometry(r, 12, 8), m.material); b.position.y = s * m.geometry.parameters.height / 2; b.castShadow = true; m.add(b); }); return m; };

  function crearManiqui() {
    const av = { root: new THREE.Group() };
    av.pelvis = seg(new THREE.BoxGeometry(0.18, 0.2, 0.34), MAT.pant); av.root.add(av.pelvis);
    av.spine = new THREE.Group(); av.spine.position.y = 0.10; av.root.add(av.spine);
    const torsoGeo = new THREE.CylinderGeometry(0.15, 0.125, 0.45, 20); torsoGeo.scale(0.78, 1, 1.25);
    av.torso = seg(torsoGeo, MAT.chaleco); av.torso.position.y = 0.225; av.spine.add(av.torso);
    const banda = new THREE.Mesh(new THREE.CylinderGeometry(0.153, 0.147, 0.05, 20), new THREE.MeshStandardMaterial({ color: 0xdddddd, roughness: 0.5 })); banda.geometry.scale(0.78, 1, 1.25); banda.position.y = 0.04; av.torso.add(banda);
    av.head = seg(new THREE.SphereGeometry(0.11, 16, 12), MAT.piel); av.head.position.y = 0.59; av.spine.add(av.head);
    const casco = seg(new THREE.SphereGeometry(0.128, 16, 8, 0, Math.PI * 2, 0, Math.PI / 2), MAT.casco); casco.position.y = 0.025; av.head.add(casco);
    [['L', 1], ['R', -1]].forEach(([s, sg]) => {
      av['sh' + s] = new THREE.Group(); av['sh' + s].position.set(0, 0.40, 0.19 * sg); av.spine.add(av['sh' + s]);
      av['ua' + s] = redond(seg(cyl(0.04, 0.04, 0.30), MAT.piel), 0.04); av['ua' + s].position.y = -0.15; av['sh' + s].add(av['ua' + s]);
      av['el' + s] = new THREE.Group(); av['el' + s].position.y = -0.30; av['sh' + s].add(av['el' + s]);
      av['fa' + s] = redond(seg(cyl(0.035, 0.035, 0.28), MAT.piel), 0.035); av['fa' + s].position.y = -0.14; av['el' + s].add(av['fa' + s]);
      av['hp' + s] = new THREE.Group(); av['hp' + s].position.set(0, -0.08, 0.09 * sg); av.root.add(av['hp' + s]);
      av['th' + s] = redond(seg(cyl(0.07, 0.07, 0.44), MAT.pant), 0.07); av['th' + s].position.y = -0.22; av['hp' + s].add(av['th' + s]);
      av['kn' + s] = new THREE.Group(); av['kn' + s].position.y = -0.44; av['hp' + s].add(av['kn' + s]);
      av['sn' + s] = redond(seg(cyl(0.055, 0.055, 0.44), MAT.pant), 0.055); av['sn' + s].position.y = -0.22; av['kn' + s].add(av['sn' + s]);
      const pie = seg(new THREE.BoxGeometry(0.26, 0.07, 0.1), MAT.bota); pie.position.set(0.06, -0.245, 0); av['sn' + s].add(pie);
    });
    return av;
  }

  function posar(av, x, ph) {
    av.root.position.set(x, 1.005 + 0.015 * Math.cos(2 * ph), 0);
    const flex = f => 0.08 + 0.85 * Math.pow(Math.max(0, f), 1.5);
    av.hpL.rotation.z = 0.5 * Math.sin(ph); av.hpR.rotation.z = -0.5 * Math.sin(ph);
    av.knL.rotation.z = -flex(Math.cos(ph)); av.knR.rotation.z = -flex(-Math.cos(ph));
    av.shL.rotation.z = -0.45 * Math.sin(ph); av.shR.rotation.z = 0.45 * Math.sin(ph);
    av.elL.rotation.z = 0.35; av.elR.rotation.z = 0.35;
    av.spine.rotation.z = -0.06; av.spine.rotation.y = 0.08 * Math.sin(ph);
  }

  const MAT_P = {
    asiento: new THREE.MeshStandardMaterial({ color: 0x56626e, roughness: 0.75 }),
    metal: new THREE.MeshStandardMaterial({ color: 0x2a2d31, roughness: 0.45, metalness: 0.5 }),
    alu: new THREE.MeshStandardMaterial({ color: 0xc3c9d0, roughness: 0.35, metalness: 0.6 }),
    peldano: new THREE.MeshStandardMaterial({ color: 0xf0a000, roughness: 0.6 })
  };
  function definirPeligro(tipo) {
    const P = [], add = (size, pos, rz, mat, wire) => P.push({ size, pos, rz: rz || 0, mat, wire });
    if (tipo === 'silla') {
      add([0.42, 0.045, 0.42], [0, 0.45, 0], 0, MAT_P.asiento);
      add([0.04, 0.45, 0.40], [0.19, 0.70, 0], 0, MAT_P.asiento);
      [[-1, -1], [-1, 1], [1, -1], [1, 1]].forEach(([a, b]) => add([0.04, 0.43, 0.04], [0.18 * a, 0.215, 0.18 * b], 0, MAT_P.metal));
      return { partes: P, masa: 6, com: 0.42, semi: 0.21 };
    }
    if (tipo === 'escalera') {
      const th = 0.2297;
      [-1, 1].forEach(z => { add([0.04, 1.54, 0.04], [0.225, 0.75, 0.25 * z], th, MAT_P.alu); add([0.04, 1.54, 0.04], [-0.225, 0.75, 0.25 * z], -th, MAT_P.alu); });
      [0.3, 0.6, 0.9, 1.2].forEach(y => add([0.13, 0.03, 0.46], [0.40 - 0.35 * y / 1.5, y, 0], 0, MAT_P.alu));
      add([0.30, 0.035, 0.50], [0, 1.5, 0], 0, MAT_P.peldano);
      add([0.03, 0.03, 0.50], [-0.26, 0.6, 0], 0, MAT_P.alu);
      return { partes: P, masa: 9, com: 0.62, semi: 0.40 };
    }
    add([0.45, 0.9, 0.45], [0, 0.45, 0], 0, new THREE.LineBasicMaterial({ color: 0xffa500 }), true);
    return { partes: P, masa: 6, com: 0.45, semi: 0.225 };
  }

  // Malla invisible que escribe profundidad: lo que está delante del peligro lo tapa (p. ej. la silla real de la foto).
  function crearOclusor(umbral) {
    if (ocl) { scene.remove(ocl); ocl.geometry.dispose(); }
    const g = geoBase.clone(), p = g.attributes.position, q = V(0, 0, 0);
    g.setAttribute('position', new THREE.BufferAttribute(p.array.slice(), 3));
    const arr = g.attributes.position.array;
    for (let i = 0; i < arr.length; i += 3) {
      q.set(arr[i], arr[i + 1], arr[i + 2]);
      const h = plane.n.dot(q.clone().sub(plane.p0));
      const k = h < umbral ? 1.6 : 1.05;
      arr[i] *= k; arr[i + 1] *= k; arr[i + 2] *= k;
    }
    ocl = new THREE.Mesh(g, new THREE.MeshBasicMaterial({ colorWrite: false, side: THREE.DoubleSide }));
    ocl.renderOrder = -1; scene.add(ocl);
  }

  function liberarSim() {
    if (!sim) return;
    scene.remove(sim.rig);
    sim.rig.traverse(m => { if (m.geometry) m.geometry.dispose(); });
    sim = null;
  }

  function armar() {
    if (!vivo || !plane) return;
    liberarSim();
    crearOclusor(0.3 * Math.abs(plane.n.dot(plane.p0)) / o.cam);
    const n = plane.n, U = n.clone();
    const entera = ob => ob.caja[0] > 3 && ob.caja[2] < W - 3 && ob.caja[3] < H - 3;
    const objeto = objetos.find(ob => ob.clase === 'chair' && entera(ob)) || objetos.find(ob => ob.clase === 'chair') || objetos[0];
    let C = null;
    if (obstaculoPix) C = sobrePlano(rayo(obstaculoPix[0], obstaculoPix[1]));
    else if (objeto) C = sobrePlano(rayo((objeto.caja[0] + objeto.caja[2]) / 2, Math.min(objeto.caja[3], 0.80 * H)));
    if (!C) {
      ui.onChip && ui.onChip('No hay peligro ubicado: haz clic en el suelo para ponerlo');
      ui.onDiag && ui.onDiag({ sinPeligro: true });
      return;
    }

    const camH = Math.abs(n.dot(plane.p0)), u = camH / o.cam;
    const horiz = v => v.sub(U.clone().multiplyScalar(U.dot(v))).normalize();
    const right = horiz(V(1, 0, 0)), haciaCam = horiz(C.clone().negate());
    const D = ({ izq: right, der: right.clone().negate(), fondo: haciaCam, cam: haciaCam.clone().negate() })[o.dir].clone();
    const Z = D.clone().cross(U).normalize();

    const rig = new THREE.Group(); rig.matrixAutoUpdate = false;
    rig.matrix.copy(new THREE.Matrix4().makeBasis(D, U, Z)).multiply(new THREE.Matrix4().makeScale(u, u, u)); rig.matrix.setPosition(C);
    rig.matrixWorldNeedsUpdate = true; scene.add(rig);

    const sombra = new THREE.Mesh(new THREE.PlaneGeometry(40, 40), new THREE.ShadowMaterial({ opacity: 0.42 }));
    sombra.rotation.x = -Math.PI / 2; sombra.position.y = 0.003; sombra.receiveShadow = true; rig.add(sombra);
    const aro = new THREE.Mesh(new THREE.RingGeometry(0.55, 0.68, 48), new THREE.MeshBasicMaterial({ color: 0xe24b4a, transparent: true, opacity: 0.55, side: THREE.DoubleSide }));
    aro.rotation.x = -Math.PI / 2; aro.position.y = 0.01; rig.add(aro);
    const av = crearManiqui(); rig.add(av.root);
    const estela = new THREE.Line(new THREE.BufferGeometry().setAttribute('position', new THREE.BufferAttribute(new Float32Array(900), 3)), new THREE.LineBasicMaterial({ color: 0xe24b4a }));
    estela.geometry.setDrawRange(0, 0); estela.frustumCulled = false; rig.add(estela);

    sol.position.copy(C).addScaledVector(U, 9 * u).addScaledVector(right, 2.5 * u); sol.target.position.copy(C);
    const sc = sol.shadow.camera; sc.left = -7 * u; sc.right = 7 * u; sc.top = 7 * u; sc.bottom = -7 * u; sc.near = 0.5 * u; sc.far = 30 * u; sc.updateProjectionMatrix();

    const world = new CANNON.World(); world.gravity.set(0, -9.82, 0); world.solver.iterations = 30;
    world.defaultContactMaterial.friction = 0.6; world.defaultContactMaterial.restitution = 0.05;
    const piso = new CANNON.Body({ mass: 0, shape: new CANNON.Plane(), collisionFilterGroup: 1, collisionFilterMask: 2 | 4 });
    piso.quaternion.setFromAxisAngle(new CANNON.Vec3(1, 0, 0), -Math.PI / 2); world.addBody(piso);
    const tipo = o.tipo, def = definirPeligro(tipo);
    const silla = new CANNON.Body({ mass: def.masa, position: new CANNON.Vec3(0, def.com + 0.012, 0), linearDamping: 0.3, angularDamping: 0.3, collisionFilterGroup: 4, collisionFilterMask: 1 | 2 });
    const caja = new THREE.Group(); caja.position.set(0, def.com + 0.012, 0);
    def.partes.forEach(p => {
      const off = [p.pos[0], p.pos[1] - def.com, p.pos[2]], sz = p.size;
      let m;
      if (p.wire) m = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(...sz)), p.mat);
      else { m = seg(new THREE.BoxGeometry(...sz), p.mat); m.receiveShadow = true; }
      m.position.set(...off); m.rotation.z = p.rz; caja.add(m);
      silla.addShape(new CANNON.Box(new CANNON.Vec3(sz[0] / 2, sz[1] / 2, sz[2] / 2)), new CANNON.Vec3(...off), new CANNON.Quaternion().setFromAxisAngle(new CANNON.Vec3(0, 0, 1), p.rz));
    });
    rig.add(caja); world.addBody(silla);
    // Resorte que mantiene la caída en su carril (ayuda de encuadre, no física).
    world.addEventListener('preStep', () => {
      if (!sim || sim.world !== world || !sim.ragdoll) return;
      for (const k in sim.defs) { const d = sim.defs[k]; if (d.b) d.b.force.z += -d.b.mass * 250 * (d.b.position.z - d.z0) - d.b.mass * 30 * d.b.velocity.z; }
    });
    const xT = -(0.51 + def.semi), tT = (-X0 + xT) / V_CAMINA, ph0 = Math.PI / 2 - 2 * Math.PI * V_CAMINA * tT / PASO;

    const defs = {
      pelvis: { m: av.pelvis, box: [0.09, 0.10, 0.17], mass: 12 }, torso: { m: av.torso, box: [0.10, 0.225, 0.17], mass: 20 }, head: { m: av.head, sph: 0.11, mass: 5 },
      uaL: { m: av.uaL, box: [0.04, 0.15, 0.04], mass: 2 }, faL: { m: av.faL, box: [0.035, 0.14, 0.035], mass: 1.5 },
      uaR: { m: av.uaR, box: [0.04, 0.15, 0.04], mass: 2 }, faR: { m: av.faR, box: [0.035, 0.14, 0.035], mass: 1.5 },
      thL: { m: av.thL, box: [0.06, 0.22, 0.06], mass: 8 }, snL: { m: av.snL, box: [0.05, 0.22, 0.05], mass: 4 },
      thR: { m: av.thR, box: [0.06, 0.22, 0.06], mass: 8 }, snR: { m: av.snR, box: [0.05, 0.22, 0.05], mass: 4 }
    };
    sim = { rig, av, defs, world, silla, caja, aro, tipo, tT, ph0, estela, nEstela: 0, t: 0, ragdoll: false, tRag: 0, last: performance.now(), U, D, C, u, right, fase: '' };
    ultimoChip = ''; ultimoHud = '';
    ui.onDiag && ui.onDiag({
      sinPeligro: false,
      objeto: (objeto && !obstaculoPix) ? { clase: objeto.clase === 'chair' ? 'silla' : objeto.clase, confianza: objeto.conf } : null,
      modelo: NOMBRE[tipo],
      suelo: Math.round(plane.inliers * 100)
    });
  }

  function aRagdoll() {
    const { rig, av, defs, world } = sim;
    rig.updateMatrixWorld(true);
    const inv = new THREE.Matrix4().copy(rig.matrixWorld).invert();
    const p = V(0, 0, 0), q = new THREE.Quaternion(), s = V(1, 1, 1);
    for (const k in defs) {
      const d = defs[k]; d.m.updateWorldMatrix(true, false);
      new THREE.Matrix4().multiplyMatrices(inv, d.m.matrixWorld).decompose(p, q, s);
      const shape = d.box ? new CANNON.Box(new CANNON.Vec3(...d.box)) : new CANNON.Sphere(d.sph);
      const b = new CANNON.Body({ mass: d.mass, shape, position: new CANNON.Vec3(p.x, p.y, p.z), quaternion: new CANNON.Quaternion(q.x, q.y, q.z, q.w), linearDamping: 0.05, angularDamping: 0.3, collisionFilterGroup: 2, collisionFilterMask: 1 | 4 });
      const pierna = k.startsWith('sn') || k.startsWith('th');
      b.velocity.set(k.startsWith('sn') ? 0.05 : pierna ? 0.6 : V_CAMINA, 0, 0);
      if (k === 'torso' || k === 'head' || k === 'pelvis') b.angularVelocity.set(0, 0, -1.1);
      world.addBody(b); d.b = b; d.z0 = p.z;
    }
    rig.attach(av.pelvis); for (const k in defs) rig.attach(defs[k].m);
    const A = (a, b, pa, pb, ax, ang, tw) => world.addConstraint(new CANNON.ConeTwistConstraint(defs[a].b, defs[b].b, { pivotA: new CANNON.Vec3(...pa), pivotB: new CANNON.Vec3(...pb), axisA: new CANNON.Vec3(...ax[0]), axisB: new CANNON.Vec3(...ax[1]), angle: ang, twistAngle: tw }));
    const up = [0, 1, 0], dn = [0, -1, 0];
    A('pelvis', 'torso', [0, 0.10, 0], [0, -0.225, 0], [up, up], 0.5, 0.35);
    A('torso', 'head', [0, 0.225, 0], [0, -0.14, 0], [up, up], 0.7, 0.6);
    [['L', 1], ['R', -1]].forEach(([s2, sg]) => {
      A('torso', 'ua' + s2, [0, 0.175, 0.19 * sg], [0, 0.15, 0], [dn, dn], 2.4, 1.0);
      A('ua' + s2, 'fa' + s2, [0, -0.15, 0], [0, 0.14, 0], [dn, dn], 1.5, 0.3);
      A('pelvis', 'th' + s2, [0, -0.08, 0.09 * sg], [0, 0.22, 0], [dn, dn], 1.3, 0.4);
      A('th' + s2, 'sn' + s2, [0, -0.22, 0], [0, 0.22, 0], [dn, dn], 1.1, 0.2);
    });
    sim.ragdoll = true; sim.tRag = sim.t;
  }

  let ultimoChip = '', ultimoHud = '';
  function frame(now) {
    if (!vivo) return;
    raf = requestAnimationFrame(frame);
    if (sim) {
      const dt = Math.min(0.05, (now - sim.last) / 1000) * o.vel; sim.last = now;
      sim.t += dt; const t = sim.t, av = sim.av;
      let txt = '';
      if (!sim.ragdoll) {
        const x = X0 + V_CAMINA * Math.min(t, sim.tT), ph = sim.ph0 + 2 * Math.PI * V_CAMINA * t / PASO;
        posar(av, x, ph);
        txt = NOMBRE[sim.tipo][0].toUpperCase() + NOMBRE[sim.tipo].slice(1) + ' en zona de paso · contacto en ' + Math.max(0, sim.tT - t).toFixed(1) + ' s';
        sim.fase = 'Caminata';
        sim.aro.material.opacity = 0.35 + 0.25 * Math.sin(now / 200);
        if (t >= sim.tT) aRagdoll();
      }
      if (sim.ragdoll) {
        const tr = t - sim.tRag;
        if (tr < 0.14) { for (const k of ['snL', 'snR']) { const b = sim.defs[k].b; b.velocity.x = Math.min(b.velocity.x, 0.05); } }
        sim.world.step(1 / 60, dt, 4);
        for (const k in sim.defs) { const d = sim.defs[k]; d.m.position.copy(d.b.position); d.m.quaternion.copy(d.b.quaternion); }
        sim.caja.position.copy(sim.silla.position); sim.caja.quaternion.copy(sim.silla.quaternion);
        let vmax = 0; for (const k in sim.defs) vmax = Math.max(vmax, sim.defs[k].b.velocity.length());
        sim.fase = tr < 0.5 ? 'Tropiezo' : (vmax > 0.35 || tr < 1.2) ? 'Caída' : 'En reposo';
        txt = sim.fase === 'Tropiezo' ? 'Tropiezo con ' + (sim.tipo === 'escalera' ? 'la escalera' : sim.tipo === 'silla' ? 'la silla' : 'el peligro') : sim.fase === 'Caída' ? 'Caída al piso' : 'Impacto contra el suelo · lesión posible';
        sim.aro.material.opacity = Math.max(0.15, 0.55 - tr * 0.2);
      }
      const hp = sim.rig.worldToLocal(sim.av.head.getWorldPosition(V(0, 0, 0)));
      if (sim.nEstela < 299 && (sim.nEstela === 0 || hp.distanceTo(V(...sim.estela.geometry.attributes.position.array.slice(sim.nEstela * 3 - 3, sim.nEstela * 3))) > 0.03)) {
        sim.estela.geometry.attributes.position.array.set([hp.x, hp.y, hp.z], sim.nEstela * 3); sim.nEstela++;
        sim.estela.geometry.setDrawRange(0, sim.nEstela); sim.estela.geometry.attributes.position.needsUpdate = true;
      }
      if (txt !== ultimoChip) { ultimoChip = txt; ui.onChip && ui.onChip(txt); }
      const hud = sim.fase + '|' + t.toFixed(1);
      if (hud !== ultimoHud) { ultimoHud = hud; ui.onHud && ui.onHud({ fase: sim.fase, t: t.toFixed(1), tipo: sim.tipo }); }
    }
    const ang = o.ang * Math.PI / 180;
    const piv = sim ? sim.C.clone() : V(0, 0, -3);
    const qy = new THREE.Quaternion().setFromAxisAngle(V(0, 1, 0), ang);
    cam.position.copy(V(0, 0, 0).sub(piv).applyQuaternion(qy).add(piv)); cam.quaternion.copy(qy);
    renderer.render(scene, cam);
  }

  const rc = new THREE.Raycaster();
  const alClic = e => {
    if (!plane) return;
    const r = c.getBoundingClientRect(), nx = ((e.clientX - r.left) / r.width) * 2 - 1, ny = -((e.clientY - r.top) / r.height) * 2 + 1;
    rc.setFromCamera({ x: nx, y: ny }, cam); const d = rc.ray.direction, orig = rc.ray.origin;
    const t = plane.n.dot(plane.p0.clone().sub(orig)) / plane.n.dot(d); if (!(t > 0)) return;
    const P = orig.clone().addScaledVector(d, t), dir = P.clone().normalize();
    obstaculoPix = [F * dir.x / -dir.z + W / 2, -F * dir.y / -dir.z + H / 2]; armar();
  };
  c.addEventListener('click', alClic);

  return {
    /** Cambia una opción: dir, tipo, vel, ang, cam, far o malla. */
    cambiar(clave, valor) {
      o[clave] = valor;
      if (!plane) return;
      if (clave === 'far') build();
      else if (clave === 'cam' || clave === 'dir' || clave === 'tipo') armar();
      else if (clave === 'malla' && mesh) mesh.material.wireframe = !!valor;
    },
    repetir() { armar(); },
    destruir() {
      vivo = false; cancelAnimationFrame(raf);
      c.removeEventListener('click', alClic);
      if (observador) observador.disconnect(); else window.removeEventListener('resize', resize);
      liberarSim();
      [mesh, ocl].forEach(m => { if (m) { m.geometry.dispose(); m.material.dispose(); } });
      if (texture) texture.dispose();
      renderer.dispose();
      try { renderer.forceContextLoss(); } catch { /* ya perdido */ }
    }
  };
}
