// Escena 3D simulada de la obra, hecha solo con geometrías simples (sin modelos externos).
// No sabe nada de React ni del backend: recibe zonas con su nivel y avisa cuando se elige una.
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { EDIFICIO, camaras, coloresNivel } from './zonas3d';

export function webglDisponible() {
  try {
    const c = document.createElement('canvas');
    return Boolean(window.WebGLRenderingContext && (c.getContext('webgl2') || c.getContext('webgl')));
  } catch { return false; }
}

const LIMITE = { x: 46, z: 40, yMax: 22 };
const suave = t => t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;

export function crearObra3D(contenedor, { onElegir, movimientoReducido = false } = {}) {
  const ancho = () => Math.max(1, contenedor.clientWidth), alto = () => Math.max(1, contenedor.clientHeight);
  const tactil = window.matchMedia?.('(pointer: coarse)').matches;
  const liviano = tactil || ancho() < 640;
  const renderer = new THREE.WebGLRenderer({ antialias: window.devicePixelRatio < 2, powerPreference: 'high-performance' });
  let ratioMax = liviano ? 1.5 : 1.75;
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, ratioMax));
  renderer.setSize(ancho(), alto());
  renderer.shadowMap.enabled = !liviano;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  renderer.domElement.className = 'obra3dcanvas';
  contenedor.appendChild(renderer.domElement);

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0xdbe7ec);
  scene.fog = new THREE.Fog(0xdbe7ec, 110, 210);
  const camera = new THREE.PerspectiveCamera(42, ancho() / alto(), 0.5, 420);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.dampingFactor = 0.08;
  controls.maxPolarAngle = Math.PI / 2 - 0.06;
  controls.minDistance = 5;
  controls.maxDistance = 130;
  controls.rotateSpeed = 0.7;
  controls.addEventListener('change', () => {
    const t = controls.target;
    t.x = THREE.MathUtils.clamp(t.x, -LIMITE.x, LIMITE.x);
    t.z = THREE.MathUtils.clamp(t.z, -LIMITE.z, LIMITE.z);
    t.y = THREE.MathUtils.clamp(t.y, 0, LIMITE.yMax);
  });

  scene.add(new THREE.HemisphereLight(0xffffff, 0x9b8a6c, 0.78));
  const sol = new THREE.DirectionalLight(0xfff6e8, 0.85);
  sol.position.set(34, 56, 26);
  sol.castShadow = true;
  sol.shadow.mapSize.set(1024, 1024);
  Object.assign(sol.shadow.camera, { left: -52, right: 52, top: 46, bottom: -46, near: 10, far: 150 });
  sol.shadow.bias = -0.0008;
  scene.add(sol);

  // Materiales compartidos por color: menos objetos en la GPU.
  const materiales = new Map();
  const mat = (color, extra) => {
    const clave = color + (extra ? JSON.stringify(extra) : '');
    if (!materiales.has(clave)) materiales.set(clave, new THREE.MeshLambertMaterial({ color, ...extra }));
    return materiales.get(clave);
  };
  const cubo = new THREE.BoxGeometry(1, 1, 1);
  function caja(padre, [w, h, d], color, [x, y, z], { sombra = true, rot } = {}) {
    const m = new THREE.Mesh(cubo, mat(color));
    m.scale.set(w, h, d);
    m.position.set(x, y, z);
    if (rot) m.rotation.set(...rot);
    m.castShadow = sombra; m.receiveShadow = true;
    padre.add(m);
    return m;
  }
  // Muchas barras delgadas en un solo objeto (andamios, pilares, rejas, enfierradura).
  function barras(lista, color, grosor = 0.12) {
    const malla = new THREE.InstancedMesh(cubo, mat(color), lista.length);
    const m4 = new THREE.Matrix4(), arriba = new THREE.Vector3(0, 1, 0), q = new THREE.Quaternion();
    lista.forEach(([a, b], i) => {
      const va = new THREE.Vector3(...a), vb = new THREE.Vector3(...b), dir = vb.clone().sub(va);
      q.setFromUnitVectors(arriba, dir.clone().normalize());
      m4.compose(va.add(vb).multiplyScalar(0.5), q, new THREE.Vector3(grosor, dir.length(), grosor));
      malla.setMatrixAt(i, m4);
    });
    malla.castShadow = true; malla.receiveShadow = true;
    scene.add(malla);
    return malla;
  }
  function tramo(a, b, ancho, color = 0x9a9387, y = 0.03) {
    const dx = b[0] - a[0], dz = b[1] - a[1], largo = Math.hypot(dx, dz);
    const m = caja(scene, [ancho, 0.04, largo + ancho * 0.6], color, [(a[0] + b[0]) / 2, y, (a[1] + b[1]) / 2], { sombra: false });
    m.rotation.y = Math.atan2(dx, dz);
  }

  // Terreno, caminos y cierre perimetral.
  const suelo = new THREE.Mesh(new THREE.PlaneGeometry(220, 180), mat(0xcdbd98));
  suelo.rotation.x = -Math.PI / 2; suelo.receiveShadow = true;
  scene.add(suelo);
  const fuera = new THREE.Mesh(new THREE.RingGeometry(70, 140, 48), mat(0xa9b98f));
  fuera.rotation.x = -Math.PI / 2; fuera.position.y = 0.01;
  scene.add(fuera);
  tramo([-32, 44], [-32, 30], 6); tramo([-32, 30], [-29, 12], 6); tramo([-29, 12], [-29, -24], 5);
  tramo([-29, -24], [0, -24], 5); tramo([0, -24], [26, -24], 5);
  const postes = [], rejas = [];
  const cerco = [[-40, 32], [40, 32], [40, -30], [-40, -30], [-40, 32]];
  for (let i = 0; i < cerco.length - 1; i++) {
    const [a, b] = [cerco[i], cerco[i + 1]], n = Math.round(Math.hypot(b[0] - a[0], b[1] - a[1]) / 4);
    for (let k = 0; k <= n; k++) {
      const x = a[0] + (b[0] - a[0]) * k / n, z = a[1] + (b[1] - a[1]) * k / n;
      if (z === 32 && x > -36 && x < -28) continue; // portón
      postes.push([[x, 0, z], [x, 2, z]]);
    }
    const tramos = i === 0 ? [[[-40, 32], [-36, 32]], [[-28, 32], [40, 32]]] : [[a, b]];
    for (const [p, r] of tramos) for (const y of [0.5, 1.9]) rejas.push([[p[0], y, p[1]], [r[0], y, r[1]]]);
  }
  barras(postes, 0x6f7d86, 0.12); barras(rejas, 0x93a1a9, 0.06);
  // Instalación de faena: dos contenedores.
  caja(scene, [6, 2.6, 2.5], 0xe9eef0, [-33, 1.3, -25]);
  caja(scene, [6, 2.6, 2.5], 0x2f6f8f, [-33, 3.9, -25]);
  caja(scene, [6, 2.6, 2.5], 0xe9eef0, [-33, 1.3, -21.8]);

  // Excavación: fondo, taludes y acopio de tierra.
  caja(scene, [14, 0.06, 10], 0x6b563f, [-17, 0.04, 9], { sombra: false });
  for (const [s, p] of [[[14.8, 0.7, 0.6], [-17, 0.35, 3.7]], [[14.8, 0.7, 0.6], [-17, 0.35, 14.3]], [[0.6, 0.7, 10], [-24.2, 0.35, 9]], [[0.6, 0.7, 10], [-9.8, 0.35, 9]]]) caja(scene, s, 0x8b7253, p);
  const tierra = new THREE.Mesh(new THREE.ConeGeometry(3, 2.4, 8), mat(0x8f7556));
  tierra.position.set(-16, 1.2, -1.5); tierra.castShadow = true; tierra.receiveShadow = true;
  scene.add(tierra);

  // Excavadora: orugas, tornamesa, pluma, brazo y balde.
  const excavadora = new THREE.Group();
  excavadora.position.set(-22.5, 0, 10);
  caja(excavadora, [4.4, 0.9, 0.9], 0x2b2b2b, [0, 0.45, -1.15]);
  caja(excavadora, [4.4, 0.9, 0.9], 0x2b2b2b, [0, 0.45, 1.15]);
  const tornamesa = new THREE.Group(); tornamesa.position.y = 0.95; excavadora.add(tornamesa);
  caja(tornamesa, [3.4, 1.2, 2.4], 0xf2b705, [-0.3, 0.6, 0]);
  caja(tornamesa, [1.3, 1.4, 1.1], 0x3c5867, [0.6, 1.9, 0.62]);
  caja(tornamesa, [1, 1, 2.3], 0x3a3a3a, [-1.9, 0.75, 0]);
  const pluma = new THREE.Group(); pluma.position.set(1.2, 1.3, -0.3); pluma.rotation.z = 0.6; tornamesa.add(pluma);
  caja(pluma, [4.2, 0.45, 0.45], 0xf2b705, [2.1, 0, 0]);
  const brazo = new THREE.Group(); brazo.position.set(4.2, 0, 0); brazo.rotation.z = -1.7; pluma.add(brazo);
  caja(brazo, [3, 0.35, 0.35], 0xe0a800, [1.5, 0, 0]);
  caja(brazo, [0.9, 0.8, 1.1], 0x4a4a4a, [3.1, -0.2, 0]);
  scene.add(excavadora);

  // Camión tolva: entra por el portón, retrocede junto a la excavadora y vuelve a salir.
  const camion = new THREE.Group();
  caja(camion, [2.4, 0.5, 7], 0x3d4247, [0, 0.95, 0]);
  caja(camion, [2.4, 2.1, 2], 0xc8462b, [0, 2.1, 2.4]);
  caja(camion, [2.2, 0.7, 0.1], 0x2f4652, [0, 2.5, 3.41]);
  caja(camion, [2.6, 1.5, 4.6], 0xa8adb0, [0, 2, -1.1]);
  const rueda = new THREE.CylinderGeometry(0.55, 0.55, 0.45, 12);
  for (const z of [2.3, -1.2, -2.6]) for (const x of [-1.15, 1.15]) {
    const r = new THREE.Mesh(rueda, mat(0x1f1f1f)); r.rotation.z = Math.PI / 2; r.position.set(x, 0.55, z); r.castShadow = true; camion.add(r);
  }
  scene.add(camion);
  const rutaCamion = new THREE.CatmullRomCurve3([[-32, 0, 46], [-32, 0, 32], [-30.5, 0, 21], [-29.4, 0, 12.5]].map(p => new THREE.Vector3(...p)));

  // Edificio en construcción: losas, pilares, losa de techo a medio hormigonar, barandas y andamio.
  const [ex, ez] = EDIFICIO.centro, { ancho: ea, fondo: ef, pisos, altoPiso } = EDIFICIO;
  const pilares = [], fierros = [], andamio = [], barandas = [];
  for (let p = 0; p <= pisos; p++) {
    const y = p * altoPiso;
    if (p < pisos) caja(scene, [ea, 0.3, ef], 0xb9bcbc, [ex, y, ez]);
    if (p > 0) for (let i = 0; i < 4; i++) for (let j = 0; j < 3; j++) {
      const x = ex - ea / 2 + 0.5 + i * (ea - 1) / 3, z = ez - ef / 2 + 0.5 + j * (ef - 1) / 2;
      pilares.push([[x, y - altoPiso, z], [x, y, z]]);
    }
  }
  const yTecho = pisos * altoPiso;
  caja(scene, [ea / 2, 0.3, ef], 0xb2b5b5, [ex - ea / 4, yTecho, ez]);
  caja(scene, [ea / 2, 0.2, ef], 0xb98a52, [ex + ea / 4, yTecho - 0.05, ez]);
  for (let x = ex + 0.6; x < ex + ea / 2; x += 0.9) fierros.push([[x, yTecho + 0.08, ez - ef / 2 + 0.4], [x, yTecho + 0.08, ez + ef / 2 - 0.4]]);
  for (let x = ex + 0.6; x < ex + ea / 2; x += 1.8) for (let z = ez - ef / 2 + 1; z < ez + ef / 2; z += 2.4) fierros.push([[x, yTecho, z], [x, yTecho + 0.9, z]]);
  // Baranda en tres bordes del techo; el borde este queda abierto donde se hormigona.
  const borde = [[ex - ea / 2, ez - ef / 2], [ex - ea / 2, ez + ef / 2], [ex + ea / 2, ez + ef / 2]];
  for (const y of [yTecho + 0.6, yTecho + 1.1]) for (let i = 0; i < borde.length - 1; i++) barandas.push([[borde[i][0], y, borde[i][1]], [borde[i + 1][0], y, borde[i + 1][1]]]);
  for (let i = 0; i < borde.length - 1; i++) for (let k = 0; k <= 6; k++) {
    const x = borde[i][0] + (borde[i + 1][0] - borde[i][0]) * k / 6, z = borde[i][1] + (borde[i + 1][1] - borde[i][1]) * k / 6;
    barandas.push([[x, yTecho, z], [x, yTecho + 1.1, z]]);
  }
  // Andamio en la fachada sur.
  const zA = ez + ef / 2 + 1.2;
  for (let x = ex - ea / 2; x <= ex + ea / 2 + 0.01; x += 3) for (const dz of [0, 1.1]) andamio.push([[x, 0, zA + dz], [x, yTecho - altoPiso + 1, zA + dz]]);
  for (let y = 1.6; y < yTecho - altoPiso + 1; y += 1.6) for (const dz of [0, 1.1]) andamio.push([[ex - ea / 2, y, zA + dz], [ex + ea / 2, y, zA + dz]]);
  for (let p = 1; p < pisos; p++) caja(scene, [ea, 0.08, 1.2], 0x9c7a4c, [ex, p * altoPiso + 0.1, zA + 0.55]);
  barras(pilares, 0xa7aaab, 0.45); barras(fierros, 0x7a4a2c, 0.05); barras(andamio, 0x5d7180, 0.08); barras(barandas, 0xe8b20e, 0.07);

  // Grúa torre que gira despacio.
  const grua = new THREE.Group(); grua.position.set(26, 0, -15);
  const mastil = [];
  for (const [dx, dz] of [[-0.6, -0.6], [0.6, -0.6], [0.6, 0.6], [-0.6, 0.6]]) mastil.push([[26 + dx, 0, -15 + dz], [26 + dx, 24, -15 + dz]]);
  for (let y = 0; y < 24; y += 2) mastil.push([[25.4, y, -15.6], [26.6, y + 2, -15.6]], [[25.4, y, -14.4], [26.6, y + 2, -14.4]], [[25.4, y, -15.6], [25.4, y + 2, -14.4]], [[26.6, y, -15.6], [26.6, y + 2, -14.4]]);
  barras(mastil, 0xe8b20e, 0.14);
  const pluma2 = new THREE.Group(); pluma2.position.y = 24; grua.add(pluma2);
  caja(pluma2, [28, 0.8, 0.9], 0xe8b20e, [8, 0.6, 0]);
  caja(pluma2, [2.6, 1.6, 1.4], 0x666b6e, [-5, 0.3, 0]);
  caja(pluma2, [1.6, 1.8, 1.6], 0x3c5867, [0.4, -0.5, 1.1]);
  const cable = caja(pluma2, [0.05, 9, 0.05], 0x333333, [14, -4.3, 0], { sombra: false });
  caja(pluma2, [2.2, 0.5, 1.2], 0x8d6b42, [14, -9, 0]);
  scene.add(grua);

  // Acopio: pallets de bloques, madera y paquetes de fierro, y una grúa horquilla.
  for (const [x, z, c, h] of [[-21, -18, 0x9fa3a3, 1.2], [-18.5, -18, 0x9fa3a3, 1.6], [-21, -12.5, 0xb98a52, 0.9], [-18.5, -12.5, 0xb98a52, 1.3], [-10, -18, 0x9fa3a3, 1]]) {
    caja(scene, [2, 0.18, 1.6], 0x8a6a42, [x, 0.09, z]); caja(scene, [1.9, h, 1.5], c, [x, 0.18 + h / 2, z]);
  }
  const paquete = [];
  for (let k = 0; k < 7; k++) paquete.push([[-14.5 + k * 0.18, 0.25, -11], [-14.5 + k * 0.18, 0.25, -17]]);
  barras(paquete, 0x7a4a2c, 0.1);
  const horquilla = new THREE.Group();
  caja(horquilla, [1.3, 1, 2.2], 0xe36414, [0, 0.8, 0]);
  caja(horquilla, [1.2, 1.1, 0.9], 0x2f4652, [0, 1.85, -0.3]);
  caja(horquilla, [0.12, 2.6, 0.12], 0x333333, [-0.45, 1.3, 1.2]); caja(horquilla, [0.12, 2.6, 0.12], 0x333333, [0.45, 1.3, 1.2]);
  caja(horquilla, [1, 0.1, 1.1], 0x333333, [0, 0.35, 1.7]);
  scene.add(horquilla);

  // Trabajadores virtuales con casco y chaleco: solo representación, no personas detectadas.
  const piernaG = new THREE.BoxGeometry(0.42, 0.82, 0.26), torsoG = new THREE.BoxGeometry(0.56, 0.68, 0.34), franjaG = new THREE.BoxGeometry(0.58, 0.07, 0.36);
  const cabezaG = new THREE.SphereGeometry(0.16, 10, 8), cascoG = new THREE.SphereGeometry(0.21, 12, 6, 0, Math.PI * 2, 0, Math.PI / 2), alaG = new THREE.CylinderGeometry(0.25, 0.25, 0.03, 12);
  function trabajador(casco = 0xffd21f) {
    const g = new THREE.Group(), cuerpo = new THREE.Group(); g.add(cuerpo);
    const piezas = [[piernaG, 0x26313b, 0.41], [torsoG, 0xff7a1a, 1.16], [franjaG, 0xe6eef2, 1.08], [cabezaG, 0xc99a74, 1.66], [cascoG, casco, 1.72], [alaG, casco, 1.72]];
    for (const [geo, color, y] of piezas) { const m = new THREE.Mesh(geo, mat(color)); m.position.y = y; m.castShadow = true; cuerpo.add(m); }
    scene.add(g);
    return { g, cuerpo };
  }
  const yP3 = 2 * altoPiso + 0.15, yT = yTecho + 0.15;
  const recorridos = [
    { y: 0, v: 0.05, puntos: [[-21, -15], [-11, -14], [-9, -19.5], [-20, -20]] },
    { y: 0, v: 0.04, puntos: [[-12, -12], [-6, -16], [-12, -21], [-20, -16]], f: 0.5 },
    { y: 0, v: 0.035, puntos: [[-24, -10], [-8, -9], [-6, -6], [-25, -7]], casco: 0xf4f6f7 },
    { y: 0, v: 0.03, puntos: [[-6, -24], [2, -22], [3, -14], [-5, -10]] },
    { y: 0, v: 0.03, puntos: [[-26, 2.2], [-8, 2.4], [-7.6, 1.4], [-26, 1.2]] },
    { y: 0, v: 0.045, puntos: [[-8, 5], [-7.4, 16], [-6.6, 15], [-7.2, 4]], casco: 0xf4f6f7 },
    { y: yP3, v: 0.04, puntos: [[5, -10], [19, -10], [19, -2], [5, -2]] },
    { y: yP3, v: 0.035, puntos: [[8, -4], [16, -8], [12, -10], [6, -7]], f: 0.4 },
    { y: yT, v: 0.03, puntos: [[5, -9], [11, -9], [11, -2.5], [5, -2.5]] },
    { y: yT, v: 0.025, puntos: [[14, -10], [19.5, -9], [19.5, -3], [14, -2.5]], casco: 0xf4f6f7 }
  ].map((r, i) => ({ ...r, ...trabajador(r.casco), u: r.f ?? i * 0.13,
    curva: new THREE.CatmullRomCurve3(r.puntos.map(([x, z]) => new THREE.Vector3(x, r.y, z)), true) }));

  // Zonas: recuadro de color, borde visible a través de las losas e indicador de riesgo.
  const grupoZonas = new THREE.Group(); scene.add(grupoZonas);
  let zonas = [], elegida = null;
  const cabezaZ = new THREE.OctahedronGeometry(0.75, 0), anilloZ = new THREE.RingGeometry(0.9, 1.25, 32), postesZ = new THREE.CylinderGeometry(0.06, 0.06, 1, 6);
  function limpiarZonas() {
    grupoZonas.traverse(o => { if (o.isMesh || o.isLine) { if (o.geometry && ![cubo, cabezaZ, anilloZ, postesZ].includes(o.geometry)) o.geometry.dispose(); o.material.dispose?.(); } });
    grupoZonas.clear();
  }
  function setZonas(lista) {
    limpiarZonas();
    zonas = (lista || []).map(z => {
      const color = coloresNivel[z.nivel] ?? coloresNivel.sin;
      const [cx, cz] = z.pos.centro, [w, d] = z.pos.tam, y = z.pos.y;
      const relleno = new THREE.Mesh(new THREE.PlaneGeometry(w, d), new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.26, depthWrite: false, side: THREE.DoubleSide }));
      relleno.rotation.x = -Math.PI / 2; relleno.position.set(cx, y, cz); relleno.userData.zona = z.id; relleno.renderOrder = 2;
      const puntos = [[-w / 2, -d / 2], [w / 2, -d / 2], [w / 2, d / 2], [-w / 2, d / 2]].map(([a, b]) => new THREE.Vector3(cx + a, y + 0.03, cz + b));
      const borde = new THREE.LineLoop(new THREE.BufferGeometry().setFromPoints(puntos), new THREE.LineBasicMaterial({ color, transparent: true, opacity: 0.85, depthTest: false }));
      borde.renderOrder = 5;
      const marco = new THREE.Group();
      for (const [s, p] of [[[w + 0.3, 0.06, 0.3], [cx, y + 0.04, cz - d / 2]], [[w + 0.3, 0.06, 0.3], [cx, y + 0.04, cz + d / 2]], [[0.3, 0.06, d], [cx - w / 2, y + 0.04, cz]], [[0.3, 0.06, d], [cx + w / 2, y + 0.04, cz]]]) {
        const m = new THREE.Mesh(cubo, new THREE.MeshBasicMaterial({ color })); m.scale.set(...s); m.position.set(...p); marco.add(m);
      }
      const [mx, my, mz] = z.pos.marcador || [cx, y + 3, cz];
      // Si el indicador queda fuera del recuadro (zona dentro del edificio), su mástil nace en el suelo.
      const fueraRecuadro = Math.abs(mx - cx) > w / 2 || Math.abs(mz - cz) > d / 2, base = fueraRecuadro ? 0 : y;
      const poste = new THREE.Mesh(postesZ, new THREE.MeshBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.8 }));
      poste.scale.y = Math.max(0.5, my - base - 0.5); poste.position.set(mx, (my + base) / 2 - 0.25, mz);
      const cabeza = new THREE.Mesh(cabezaZ, new THREE.MeshLambertMaterial({ color, emissive: color, emissiveIntensity: 0.35 }));
      cabeza.position.set(mx, my, mz); cabeza.userData.zona = z.id; cabeza.castShadow = true;
      const anillo = new THREE.Mesh(anilloZ, new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0, depthWrite: false, side: THREE.DoubleSide }));
      anillo.rotation.x = -Math.PI / 2; anillo.position.set(cx, y + 0.06, cz);
      grupoZonas.add(relleno, borde, marco, poste, cabeza, anillo);
      return { ...z, relleno, borde, marco, cabeza, anillo, ancla: new THREE.Vector3(mx, my + 1.3, mz) };
    });
    seleccionar(elegida);
  }
  function seleccionar(id) {
    elegida = id;
    for (const z of zonas) {
      const si = z.id === id;
      z.relleno.material.opacity = si ? 0.5 : 0.24;
      z.borde.material.opacity = si ? 1 : 0.55;
      z.marco.visible = si || !elegida;
      z.cabeza.scale.setScalar(si ? 1.45 : 1);
    }
  }

  // Etiquetas HTML que siguen a cada zona (las pinta React; aquí solo se mueven).
  let etiquetas = new Map();
  const v = new THREE.Vector3();
  function moverEtiquetas() {
    const w = ancho(), h = alto();
    for (const z of zonas) {
      const el = etiquetas.get(z.id);
      if (!el) continue;
      v.copy(z.ancla).project(camera);
      const dentro = v.z < 1 && v.x > -1.1 && v.x < 1.1 && v.y > -1.1 && v.y < 1.1;
      el.style.visibility = dentro ? 'visible' : 'hidden';
      if (dentro) el.style.transform = `translate(-50%, -100%) translate(${((v.x + 1) / 2 * w).toFixed(1)}px, ${((1 - v.y) / 2 * h).toFixed(1)}px)`;
    }
  }

  // Cámaras virtuales con transición suave.
  let viaje = null;
  function destinoCamara(id) {
    const c = camaras.find(k => k.id === id) || camaras[0];
    const aspecto = ancho() / alto(), lejos = aspecto < 1.3 ? Math.min(2.3, 1.3 / aspecto) : 1;
    const mira = new THREE.Vector3(...c.mira), pos = new THREE.Vector3(...c.pos).sub(mira).multiplyScalar(lejos).add(mira);
    return { pos, mira };
  }
  function irACamara(id, inmediato = false) { viajar(destinoCamara(id), inmediato); }
  // Acerca la cámara a una zona elegida, mirándola desde el sureste.
  function enfocar(id) {
    const z = zonas.find(k => k.id === id);
    if (!z) return;
    const [cx, cz] = z.pos.centro, [w, d] = z.pos.tam, y = z.pos.y, r = Math.max(w, d);
    const aspecto = ancho() / alto(), lejos = aspecto < 1.3 ? Math.min(2.3, 1.3 / aspecto) : 1;
    const mira = new THREE.Vector3(cx, y + 1, cz);
    viajar({ mira, pos: mira.clone().add(new THREE.Vector3(r * 0.9, r * 0.75 + 4, r * 1.1).multiplyScalar(lejos)) });
  }
  function viajar({ pos, mira }, inmediato = false) {
    if (inmediato || movimientoReducido) {
      viaje = null; camera.position.copy(pos); controls.target.copy(mira); controls.update(); return;
    }
    viaje = { desde: camera.position.clone(), mirarDesde: controls.target.clone(), pos, mira, t: 0, dur: 1.3 };
    controls.enabled = false;
  }
  irACamara('general', true);

  // Elegir una zona tocando o haciendo clic (sin confundirlo con arrastrar la cámara).
  const rayo = new THREE.Raycaster(), puntero = new THREE.Vector2();
  let inicio = null;
  const tocada = e => {
    const r = renderer.domElement.getBoundingClientRect();
    puntero.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    rayo.setFromCamera(puntero, camera);
    const objetivos = zonas.flatMap(z => [z.cabeza, z.relleno]);
    return rayo.intersectObjects(objetivos, false)[0]?.object.userData.zona || null;
  };
  const abajo = e => { inicio = { x: e.clientX, y: e.clientY, t: performance.now() }; };
  const arriba = e => {
    if (!inicio) return;
    const quieto = Math.hypot(e.clientX - inicio.x, e.clientY - inicio.y) < 7 && performance.now() - inicio.t < 600;
    inicio = null;
    if (!quieto) return;
    const id = tocada(e);
    if (id) onElegir?.(id);
  };
  let ultimoMov = 0;
  const encima = e => {
    if (e.pointerType !== 'mouse' || inicio || performance.now() - ultimoMov < 80) return;
    ultimoMov = performance.now();
    renderer.domElement.style.cursor = tocada(e) ? 'pointer' : 'grab';
  };
  renderer.domElement.addEventListener('pointerdown', abajo);
  renderer.domElement.addEventListener('pointerup', arriba);
  renderer.domElement.addEventListener('pointermove', encima);

  // Bucle de dibujo: se pausa si la escena no se ve. Si el equipo va lento, baja la calidad.
  const reloj = new THREE.Clock();
  let tiempo = 0, cuadros = 0, acumulado = 0, lentos = 0, ligero = liviano;
  const pos = new THREE.Vector3(), tan = new THREE.Vector3();
  function animar(dt) {
    tiempo += dt;
    // Gira entre el foso (este) y la tolva del camión (oeste).
    tornamesa.rotation.y = -(1 - Math.cos(tiempo * 0.45)) / 2 * 2.8;
    pluma.rotation.z = 0.55 + Math.sin(tiempo * 0.9) * 0.18;
    brazo.rotation.z = -1.7 + Math.sin(tiempo * 0.9 + 1) * 0.35;
    pluma2.rotation.y = Math.sin(tiempo * 0.08) * 1.3 + 0.8;
    cable.scale.y = 9 + Math.sin(tiempo * 0.3) * 2;
    // Camión: 9 s entrando en reversa, 6 s cargando, 9 s saliendo, 4 s fuera.
    const ciclo = tiempo % 28, u = ciclo < 9 ? suave(ciclo / 9) : ciclo < 15 ? 1 : ciclo < 24 ? 1 - suave((ciclo - 15) / 9) : 0;
    rutaCamion.getPointAt(u, pos); rutaCamion.getTangentAt(Math.min(0.999, Math.max(0.001, u)), tan);
    camion.position.copy(pos); camion.rotation.y = Math.atan2(-tan.x, -tan.z);
    const h = (Math.sin(tiempo * 0.25) + 1) / 2;
    horquilla.position.set(-26, 0, -22 + h * 8); horquilla.rotation.y = Math.PI;
    for (const r of recorridos) {
      r.u = (r.u + dt * r.v * 30 / r.curva.getLength()) % 1;
      r.curva.getPointAt(r.u, pos); r.curva.getTangentAt(r.u, tan);
      r.g.position.copy(pos); r.g.rotation.y = Math.atan2(tan.x, tan.z);
      r.cuerpo.position.y = Math.abs(Math.sin(tiempo * 7 + r.u * 40)) * 0.05;
    }
    for (const z of zonas) {
      z.cabeza.rotation.y += dt * 0.9;
      z.cabeza.position.y = z.ancla.y - 1.3 + Math.sin(tiempo * 2 + z.ancla.x) * 0.15;
      if (z.nivel === 'alto' || z.id === elegida) {
        const p = (tiempo * 0.7) % 1;
        z.anillo.scale.setScalar(1 + p * 2.2); z.anillo.material.opacity = (1 - p) * 0.7;
      } else z.anillo.material.opacity = 0;
    }
  }
  function cuadro() {
    const dt = Math.min(reloj.getDelta(), 0.1);
    if (!movimientoReducido) animar(dt); else if (!tiempo) animar(0.016);
    if (viaje) {
      viaje.t = Math.min(1, viaje.t + dt / viaje.dur);
      const k = suave(viaje.t);
      camera.position.lerpVectors(viaje.desde, viaje.pos, k);
      controls.target.lerpVectors(viaje.mirarDesde, viaje.mira, k);
      if (viaje.t >= 1) { viaje = null; controls.enabled = true; }
    }
    controls.update();
    renderer.render(scene, camera);
    moverEtiquetas();
    cuadros++; acumulado += dt;
    if (acumulado >= 1) {
      const fps = Math.round(cuadros / acumulado);
      contenedor.dataset.fps = String(fps);
      lentos = fps < 28 ? lentos + 1 : 0;
      if (lentos >= 3 && !ligero) {
        ligero = true; ratioMax = 1;
        renderer.shadowMap.enabled = false; sol.castShadow = false;
        renderer.setPixelRatio(1); contenedor.dataset.calidad = 'ligera';
      }
      cuadros = 0; acumulado = 0;
    }
  }
  let visible = true, corriendo = false;
  const actualizarBucle = () => {
    const debe = visible && !document.hidden;
    if (debe === corriendo) return;
    corriendo = debe;
    reloj.getDelta();
    renderer.setAnimationLoop(debe ? cuadro : null);
  };
  const io = new IntersectionObserver(([e]) => { visible = e.isIntersecting; actualizarBucle(); });
  io.observe(contenedor);
  document.addEventListener('visibilitychange', actualizarBucle);
  actualizarBucle();
  contenedor.dataset.calidad = ligero ? 'ligera' : 'normal';

  const ro = new ResizeObserver(() => {
    renderer.setSize(ancho(), alto());
    camera.aspect = ancho() / alto();
    camera.updateProjectionMatrix();
  });
  ro.observe(contenedor);

  return {
    setZonas, seleccionar, irACamara, enfocar,
    setEtiquetas: mapa => { etiquetas = mapa; moverEtiquetas(); },
    dispose() {
      renderer.setAnimationLoop(null);
      io.disconnect(); ro.disconnect();
      document.removeEventListener('visibilitychange', actualizarBucle);
      renderer.domElement.removeEventListener('pointerdown', abajo);
      renderer.domElement.removeEventListener('pointerup', arriba);
      renderer.domElement.removeEventListener('pointermove', encima);
      controls.dispose();
      limpiarZonas();
      scene.traverse(o => { if (o.geometry) o.geometry.dispose(); });
      for (const m of materiales.values()) m.dispose();
      renderer.dispose();
      renderer.forceContextLoss();
      renderer.domElement.remove();
    }
  };
}
