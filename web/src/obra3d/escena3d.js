// Escena 3D simulada de la obra, hecha solo con geometrías simples (sin modelos externos).
// No sabe nada de React ni del backend: recibe zonas con su nivel y avisa cuando se elige una.
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { EDIFICIO, camaras, coloresNivel, recorridosTrabajadores, recorridosPeatones } from './zonas3d';
import { debeCensurar, motivoCensura } from './censura3d';
import { peligros3d } from './peligros3d';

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
  // Vereda y calle frente a la obra, fuera del cerco: por ahí pasan los peatones.
  caja(scene, [220, 0.16, 5], 0xc4c1b8, [0, 0.08, 36.4], { sombra: false });
  caja(scene, [220, 0.2, 0.3], 0x9d9a92, [0, 0.1, 39], { sombra: false });
  caja(scene, [220, 0.04, 9], 0x5a5e61, [0, 0.03, 43.6], { sombra: false });
  for (let x = -100; x < 110; x += 8) caja(scene, [3.5, 0.02, 0.25], 0xe9e4d4, [x, 0.06, 43.6], { sombra: false });
  // Postes de las cámaras fijas: un brazo corto y la carcasa apuntando a lo que vigilan.
  const postesCam = [];
  for (const c of camaras.filter(k => k.fija)) {
    const [x, y, z] = c.pos, dir = new THREE.Vector3(c.mira[0] - x, 0, c.mira[2] - z).normalize();
    const bx = x - dir.x * 0.6, bz = z - dir.z * 0.6;
    postesCam.push([[bx, 0, bz], [bx, y + 0.2, bz]]);
    const carcasa = new THREE.Group(); carcasa.position.set(x, y, z);
    carcasa.lookAt(c.mira[0], c.mira[1], c.mira[2]);
    caja(carcasa, [0.34, 0.3, 0.7], 0xf2f4f5, [0, 0, 0]);
    caja(carcasa, [0.2, 0.2, 0.06], 0x1b2329, [0, 0, 0.37], { sombra: false });
    caja(carcasa, [0.44, 0.05, 0.8], 0xd5dadd, [0, 0.18, -0.02]);
    carcasa.userData.camara = c.id;
    scene.add(carcasa);
  }
  barras(postesCam, 0x59656d, 0.14);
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
  // Material suelto en una ruta de circulación (factor «desorden»): tablas cruzadas y bloques caídos.
  for (const [x, z, r] of [[-10.2, -12, 0.4], [-8.4, -13.1, -0.7], [-9.3, -11.6, 1.2]]) caja(scene, [2.4, 0.08, 0.25], 0xb98a52, [x, 0.06, z], { rot: [0, r, 0] });
  for (const [x, z] of [[-7.6, -11.8], [-8.1, -12.4], [-10.6, -13.4], [-9.6, -13.6]]) caja(scene, [0.4, 0.2, 0.2], 0x9fa3a3, [x, 0.1, z], { rot: [0, x * 1.7, 0] });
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
  const alturas = { suelo: 0, piso3: 2 * altoPiso + 0.15, techo: yTecho + 0.15 };
  // Hasta que la app diga quién tiene consentimiento, todos se censuran (fallo cerrado).
  const recorridos = recorridosTrabajadores.map((r, i) => ({ ...r, y: alturas[r.nivel] ?? 0, ...trabajador(r.casco), u: r.f ?? i * 0.13,
    persona: { tipo: 'trabajador' },
    curva: new THREE.CatmullRomCurve3(r.puntos.map(([x, z]) => new THREE.Vector3(x, alturas[r.nivel] ?? 0, z)), true) }));

  // Peatones: ropa de calle, sin casco ni chaleco. Siempre censurados.
  const cuerpoCalleG = new THREE.BoxGeometry(0.52, 0.66, 0.3), peloG = new THREE.SphereGeometry(0.175, 10, 6, 0, Math.PI * 2, 0, Math.PI / 1.8);
  function peaton({ camisa, pantalon, pelo }) {
    const g = new THREE.Group(), cuerpo = new THREE.Group(); g.add(cuerpo);
    for (const [geo, color, y] of [[piernaG, pantalon, 0.41], [cuerpoCalleG, camisa, 1.15], [cabezaG, 0xc99a74, 1.64], [peloG, pelo, 1.67]]) {
      const m = new THREE.Mesh(geo, mat(color)); m.position.y = y; m.castShadow = true; cuerpo.add(m);
    }
    scene.add(g);
    return { g, cuerpo };
  }
  const peatones = recorridosPeatones.map((r, i) => {
    const p = { ...r, ...peaton(r), u: r.f ?? i * 0.2, persona: { tipo: 'peaton' } };
    if (r.quieto) { p.g.position.set(r.quieto[0], 0.16, r.quieto[1]); p.g.rotation.y = r.mira ?? 0; }
    else p.curva = new THREE.CatmullRomCurve3(r.puntos.map(([x, z]) => new THREE.Vector3(x, 0.16, z)), true);
    return p;
  });
  const personas = [...recorridos, ...peatones];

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

  // Áreas de peligro (un factor del motor en un lugar de la escena): franjas amarillas y negras y un letrero.
  // Encendidas si el motor dice que ese factor aporta riesgo en su zona a la hora elegida; tenues si no.
  const grupoPeligros = new THREE.Group(); scene.add(grupoPeligros);
  const franjas = (() => {
    const c = document.createElement('canvas'); c.width = c.height = 64; const g = c.getContext('2d');
    g.fillStyle = '#1d1d1b'; g.fillRect(0, 0, 64, 64); g.fillStyle = '#f2c200';
    for (let i = 0; i < 192; i += 32) { g.beginPath(); g.moveTo(i, 0); g.lineTo(i + 16, 0); g.lineTo(i - 48, 64); g.lineTo(i - 64, 64); g.closePath(); g.fill(); }
    const t = new THREE.CanvasTexture(c); t.wrapS = t.wrapT = THREE.RepeatWrapping; return t;
  })();
  const letreroTex = (() => {
    const c = document.createElement('canvas'); c.width = c.height = 128; const g = c.getContext('2d');
    g.fillStyle = '#f2c200'; g.strokeStyle = '#1d1d1b'; g.lineWidth = 10; g.lineJoin = 'round';
    g.beginPath(); g.moveTo(64, 12); g.lineTo(120, 112); g.lineTo(8, 112); g.closePath(); g.fill(); g.stroke();
    g.fillStyle = '#1d1d1b'; g.fillRect(58, 44, 12, 38); g.fillRect(58, 90, 12, 12);
    return new THREE.CanvasTexture(c);
  })();
  const texturas = [franjas, letreroTex];
  function tira(padre, largo, grosor, x, z, giro) {
    const tex = franjas.clone(); tex.needsUpdate = true; tex.repeat.set(Math.max(1, Math.round(largo / 1.1)), 1); texturas.push(tex);
    const m = new THREE.Mesh(new THREE.PlaneGeometry(largo, grosor), new THREE.MeshBasicMaterial({ map: tex, transparent: true, depthWrite: false, side: THREE.DoubleSide }));
    m.rotation.set(-Math.PI / 2, 0, giro); m.position.set(x, 0, z); m.renderOrder = 3; padre.add(m);
    return m;
  }
  const peligros = peligros3d.map(p => {
    const g = new THREE.Group(), [cx, cz] = p.centro, tiras = [];
    g.position.set(cx, p.y, cz); g.rotation.y = p.rot || 0;
    let relleno = null;
    if (p.forma === 'circulo') {
      const tex = franjas.clone(); tex.needsUpdate = true; tex.repeat.set(p.radio * 1.6, p.radio * 1.6); texturas.push(tex);
      const aro = new THREE.Mesh(new THREE.RingGeometry(p.radio - 0.45, p.radio, 48), new THREE.MeshBasicMaterial({ map: tex, transparent: true, depthWrite: false, side: THREE.DoubleSide }));
      aro.rotation.x = -Math.PI / 2; aro.renderOrder = 3; g.add(aro); tiras.push(aro);
      relleno = new THREE.Mesh(new THREE.CircleGeometry(p.radio - 0.45, 40), new THREE.MeshBasicMaterial({ color: 0xf2c200, transparent: true, depthWrite: false, side: THREE.DoubleSide }));
    } else {
      const [w, d] = p.tam, t = 0.42;
      tiras.push(tira(g, w, t, 0, -d / 2 + t / 2, 0), tira(g, w, t, 0, d / 2 - t / 2, 0), tira(g, d - 2 * t, t, -w / 2 + t / 2, 0, Math.PI / 2), tira(g, d - 2 * t, t, w / 2 - t / 2, 0, Math.PI / 2));
      if (p.forma === 'rect') relleno = new THREE.Mesh(new THREE.PlaneGeometry(w - 2 * t, d - 2 * t), new THREE.MeshBasicMaterial({ color: 0xf2c200, transparent: true, depthWrite: false, side: THREE.DoubleSide }));
    }
    if (relleno) { relleno.rotation.x = -Math.PI / 2; relleno.position.y = -0.01; relleno.renderOrder = 2; g.add(relleno); }
    const letrero = new THREE.Sprite(new THREE.SpriteMaterial({ map: letreroTex, transparent: true, depthWrite: false }));
    letrero.scale.setScalar(1.3); letrero.position.y = 2.1; g.add(letrero);
    grupoPeligros.add(g);
    return { ...p, g, tiras, relleno, letrero, activo: false, ancla: new THREE.Vector3(cx, p.y + 3, cz) };
  });
  function setPeligros(estado) {
    const porId = new Map((estado || []).map(e => [e.id, e]));
    for (const p of peligros) {
      p.activo = Boolean(porId.get(p.id)?.activo);
      for (const t of p.tiras) t.material.opacity = p.activo ? 0.95 : 0.4;
      if (p.relleno) p.relleno.material.opacity = p.activo ? 0.2 : 0.05;
      p.letrero.material.opacity = p.activo ? 1 : 0.5;
      p.letrero.scale.setScalar(p.activo ? 1.5 : 1.1);
    }
  }
  setPeligros([]);

  // Etiquetas HTML que siguen a cada zona y a cada peligro (las pinta React; aquí solo se mueven).
  let etiquetas = new Map(), etiquetasPeligro = new Map();
  function ubicar(el, ancla, w, h) {
    v.copy(ancla).project(camera);
    const dentro = v.z < 1 && v.x > -1.1 && v.x < 1.1 && v.y > -1.1 && v.y < 1.1;
    el.style.visibility = dentro ? 'visible' : 'hidden';
    if (dentro) el.style.transform = `translate(-50%, -100%) translate(${((v.x + 1) / 2 * w).toFixed(1)}px, ${((1 - v.y) / 2 * h).toFixed(1)}px)`;
  }
  const v = new THREE.Vector3();
  function moverEtiquetas() {
    const w = ancho(), h = alto();
    for (const z of zonas) {
      const el = etiquetas.get(z.id);
      if (!el) continue;
      ubicar(el, z.ancla, w, h);
    }
    for (const p of peligros) {
      const el = etiquetasPeligro.get(p.id);
      if (!el) continue;
      if (!grupoPeligros.visible) { el.style.visibility = 'hidden'; continue; }
      ubicar(el, p.ancla, w, h);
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
  // Lente: en pantallas angostas la cámara fija abre el ángulo para no perder lo que vigila (como un gran angular).
  let fija = null;
  function ajustarLente() {
    const aspecto = ancho() / alto(), base = fija?.fov ?? 42;
    const fov = fija && aspecto < 1.5 ? Math.min(82, 2 * THREE.MathUtils.radToDeg(Math.atan(Math.tan(THREE.MathUtils.degToRad(base / 2)) * 1.5 / aspecto))) : base;
    camera.aspect = aspecto; camera.fov = fov; camera.updateProjectionMatrix();
  }
  // Las cámaras fijas cortan de inmediato (como un monitor de vigilancia) y no se pueden girar.
  function irACamara(id, inmediato = false) {
    const c = camaras.find(k => k.id === id) || camaras[0];
    fija = c.fija ? c : null;
    ajustarLente();
    controls.enabled = !fija;
    renderer.domElement.style.cursor = fija ? 'default' : '';
    contenedor.dataset.camara = c.id;
    if (fija) viajar({ pos: new THREE.Vector3(...c.pos), mira: new THREE.Vector3(...c.mira) }, true);
    else viajar(destinoCamara(id), inmediato);
  }
  // Acerca la cámara a una zona elegida, mirándola desde el sureste. Una cámara fija no se mueve.
  function enfocar(id) {
    const z = zonas.find(k => k.id === id);
    if (!z || fija) return;
    const [cx, cz] = z.pos.centro, [w, d] = z.pos.tam, y = z.pos.y, r = Math.max(w, d);
    const aspecto = ancho() / alto(), lejos = aspecto < 1.3 ? Math.min(2.3, 1.3 / aspecto) : 1;
    const mira = new THREE.Vector3(cx, y + 1, cz);
    viajar({ mira, pos: mira.clone().add(new THREE.Vector3(r * 0.9, r * 0.75 + 4, r * 1.1).multiplyScalar(lejos)) });
  }
  function viajar({ pos, mira }, inmediato = false) {
    if (inmediato || movimientoReducido) {
      viaje = null; camera.position.copy(pos); controls.target.copy(mira); controls.update(); controls.enabled = !fija; return;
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
    renderer.domElement.style.cursor = tocada(e) ? 'pointer' : fija ? 'default' : 'grab';
  };
  renderer.domElement.addEventListener('pointerdown', abajo);
  renderer.domElement.addEventListener('pointerup', arriba);
  renderer.domElement.addEventListener('pointermove', encima);

  // Censura simulada: pixela en pantalla el recuadro de cada persona que debe censurarse (peatones y trabajadores
  // sin consentimiento vigente) y lo sigue al moverse. Se dibuja en una capa 2D encima del lienzo, justo después
  // de cada cuadro. Quien tiene consentimiento vigente se ve y lleva una marca verde.
  const capa = document.createElement('canvas'); capa.className = 'obra3dcensura'; capa.setAttribute('aria-hidden', 'true');
  contenedor.appendChild(capa);
  const ctx = capa.getContext('2d'), mini = document.createElement('canvas'), mctx = mini.getContext('2d');
  const pies = new THREE.Vector3(), cabeza = new THREE.Vector3(), pecho = new THREE.Vector3(), haciaPersona = new THREE.Vector3();
  const rayoOculta = new THREE.Raycaster();
  // Lo que puede tapar a una persona: todo menos el suelo, las zonas, las carcasas de cámara y las propias personas.
  const tapan = () => scene.children.filter(o => o !== suelo && o !== fuera && o !== grupoZonas && o !== grupoPeligros && !o.userData.camara && !personas.some(p => p.g === o) && !o.isLight);
  let obstaculos = null, cuadroCensura = 0;
  // Oculta por completo detrás de algo: se prueba la cabeza y el pecho; si se ve uno, se censura.
  function oculta(p) {
    for (const altura of [1.7, 1.1]) {
      pecho.copy(p.g.position); pecho.y += altura;
      haciaPersona.copy(pecho).sub(camera.position);
      const dist = haciaPersona.length();
      rayoOculta.set(camera.position, haciaPersona.normalize()); rayoOculta.near = 1; rayoOculta.far = dist - 0.4;
      if (!rayoOculta.intersectObjects(obstaculos, true).length) return false;
    }
    return true;
  }
  function censurar() {
    const dpr = renderer.getPixelRatio(), lienzo = renderer.domElement, W = lienzo.width, H = lienzo.height;
    if (capa.width !== W || capa.height !== H) { capa.width = W; capa.height = H; }
    ctx.clearRect(0, 0, W, H);
    obstaculos ||= tapan();
    const revisar = cuadroCensura++ % 6 === 0;
    const w = ancho(), h = alto();
    for (const p of personas) {
      const censura = debeCensurar(p.persona);
      pies.copy(p.g.position); cabeza.copy(p.g.position); cabeza.y += 1.95;
      pies.project(camera); cabeza.project(camera);
      if (pies.z > 1 || cabeza.z > 1) { p.oculta = false; continue; }
      const y0 = (1 - cabeza.y) / 2 * h, y1 = (1 - pies.y) / 2 * h, cx = ((pies.x + cabeza.x) / 2 + 1) / 2 * w;
      const alto2 = Math.max(6, (y1 - y0) * 1.12), ancho2 = Math.max(5, alto2 * 0.56);
      const x = cx - ancho2 / 2, y = y0 - alto2 * 0.06;
      if (x > w || y > h || x + ancho2 < 0 || y + alto2 < 0) { p.oculta = false; continue; }
      if (revisar) p.oculta = oculta(p);
      if (p.oculta) continue;
      const sx = Math.max(0, Math.floor(x * dpr)), sy = Math.max(0, Math.floor(y * dpr));
      const sw = Math.min(W - sx, Math.ceil(ancho2 * dpr)), sh = Math.min(H - sy, Math.ceil(alto2 * dpr));
      if (sw < 2 || sh < 2) continue;
      if (censura) {
        // Bloques grandes: con unos 3 de ancho la figura queda irreconocible a cualquier distancia.
        const bloque = Math.max(3 * dpr, sw / 3.2), mw = Math.max(1, Math.round(sw / bloque)), mh = Math.max(1, Math.round(sh / bloque));
        if (mini.width < mw || mini.height < mh) { mini.width = Math.max(mini.width, mw); mini.height = Math.max(mini.height, mh); }
        mctx.imageSmoothingEnabled = true;
        mctx.drawImage(lienzo, sx, sy, sw, sh, 0, 0, mw, mh);
        ctx.imageSmoothingEnabled = false;
        ctx.drawImage(mini, 0, 0, mw, mh, sx, sy, sw, sh);
        ctx.lineWidth = Math.max(1, dpr); ctx.strokeStyle = 'rgba(23,39,49,.85)';
        ctx.strokeRect(sx + 0.5, sy + 0.5, sw - 1, sh - 1);
      } else {
        // Esquinas verdes: persona visible porque tiene consentimiento vigente.
        const l = Math.min(sw, sh) * 0.3;
        ctx.lineWidth = Math.max(1.5, 1.5 * dpr); ctx.strokeStyle = '#3fbf74';
        ctx.beginPath();
        for (const [ax, ay, dx, dy] of [[sx, sy, 1, 1], [sx + sw, sy, -1, 1], [sx, sy + sh, 1, -1], [sx + sw, sy + sh, -1, -1]]) {
          ctx.moveTo(ax + dx * l, ay); ctx.lineTo(ax, ay); ctx.lineTo(ax, ay + dy * l);
        }
        ctx.stroke();
      }
      // Rótulo con el motivo cuando la persona se ve grande (cámaras fijas cercanas).
      if (fija && sh > 48 * dpr) {
        const texto = motivoCensura(p.persona), fs = Math.round(11 * dpr);
        ctx.font = `700 ${fs}px system-ui, sans-serif`;
        const tw = ctx.measureText(texto).width + 8 * dpr, ty = Math.max(0, sy - fs - 6 * dpr);
        ctx.fillStyle = censura ? 'rgba(23,39,49,.88)' : 'rgba(31,122,72,.92)';
        ctx.fillRect(sx, ty, tw, fs + 6 * dpr);
        ctx.fillStyle = '#fff'; ctx.textBaseline = 'top';
        ctx.fillText(texto, sx + 4 * dpr, ty + 3 * dpr);
      }
    }
  }
  function setPersonas(lista) {
    recorridos.forEach((r, i) => { r.persona = (lista || [])[i] || { tipo: 'trabajador' }; });
  }

  // Bucle de dibujo: se pausa si la escena no se ve. Si el equipo va lento, baja la calidad.
  const reloj = new THREE.Clock();
  let msCensura = 0, tiempo = 0, cuadros = 0, acumulado = 0, lentos = 0, ligero = liviano;
  const pos = new THREE.Vector3(), tan = new THREE.Vector3(), gancho = new THREE.Vector3();
  function animar(dt) {
    tiempo += dt;
    // Gira entre el foso (este) y la tolva del camión (oeste).
    tornamesa.rotation.y = -(1 - Math.cos(tiempo * 0.45)) / 2 * 2.8;
    pluma.rotation.z = 0.55 + Math.sin(tiempo * 0.9) * 0.18;
    brazo.rotation.z = -1.7 + Math.sin(tiempo * 0.9 + 1) * 0.35;
    pluma2.rotation.y = Math.sin(tiempo * 0.08) * 1.3 + 0.8;
    // El área de carga suspendida va bajo el gancho de la grúa.
    pluma2.updateMatrixWorld();
    gancho.set(14, -9, 0).applyMatrix4(pluma2.matrixWorld);
    for (const p of peligros) {
      if (p.sigue === 'gancho') { p.g.position.x = gancho.x; p.g.position.z = gancho.z; p.ancla.set(gancho.x, p.y + 3, gancho.z); }
      if (p.activo && p.relleno) p.relleno.material.opacity = 0.14 + (Math.sin(tiempo * 3) + 1) * 0.08;
    }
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
    for (const p of peatones) {
      if (!p.curva) { p.cuerpo.rotation.y = Math.sin(tiempo * 0.4) * 0.5; continue; }
      p.u = (p.u + dt * p.v * 30 / p.curva.getLength()) % 1;
      p.curva.getPointAt(p.u, pos); p.curva.getTangentAt(p.u, tan);
      p.g.position.copy(pos); p.g.rotation.y = Math.atan2(tan.x, tan.z);
      p.cuerpo.position.y = Math.abs(Math.sin(tiempo * 7 + p.u * 90)) * 0.05;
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
      if (viaje.t >= 1) { viaje = null; controls.enabled = !fija; }
    }
    if (!fija) controls.update();
    renderer.render(scene, camera);
    const t0 = performance.now();
    censurar();
    msCensura += performance.now() - t0;
    moverEtiquetas();
    cuadros++; acumulado += dt;
    if (acumulado >= 1) {
      const fps = Math.round(cuadros / acumulado);
      contenedor.dataset.fps = String(fps);
      contenedor.dataset.censuraMs = (msCensura / Math.max(1, cuadros)).toFixed(2); msCensura = 0;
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
    ajustarLente();
  });
  ro.observe(contenedor);

  return {
    setZonas, seleccionar, irACamara, enfocar, setPersonas,
    setEtiquetas: mapa => { etiquetas = mapa; moverEtiquetas(); },
    setEtiquetasPeligro: mapa => { etiquetasPeligro = mapa; moverEtiquetas(); },
    setPeligros, mostrarPeligros: si => { grupoPeligros.visible = si; moverEtiquetas(); },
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
      grupoPeligros.traverse(o => o.material?.dispose());
      for (const t of texturas) t.dispose();
      renderer.dispose();
      renderer.forceContextLoss();
      renderer.domElement.remove();
      capa.remove();
    }
  };
}
