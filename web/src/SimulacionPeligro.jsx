// Simulación ilustrativa de un tropiezo sobre una escena del contrato v1.3.
// Sale de docs/prototipo-simulacion/index.html: la lógica de three.js y cannon.js se copió tal cual;
// cambian los controles (React en vez de getElementById) y la limpieza al desmontar.
//
// Props:
//   escena   objeto de docs/ejemplos/escena.json (fondo_jpg, profundidad_png, peligros[]...). Sin fetch aquí.
//   onCerrar función opcional; si está, se muestra el botón "Cerrar".
import React, { useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import * as CANNON from 'cannon';

// ---- Constantes con nombre (antes estaban sueltas en el prototipo) ----
const HFOV_GRADOS = 70;
const V_CAMINA = 1.3; // m/s del maniquí
const X0 = -3.2; // dónde parte el maniquí (m, a lo largo de su camino)
const PASO = 1.45; // largo de un ciclo de paso (m)
const ALTO_MANIQUI_M = 1.8;
const MASA_PELIGRO = { silla: 6, escalera: 9, marca: 6 }; // kg
const MASAS_MANIQUI = { pelvis: 12, torso: 20, head: 5, ua: 2, fa: 1.5, th: 8, sn: 4 }; // kg por segmento
const V_PIERNA_AL_CAER = 0.6; // m/s de muslos al pasar a ragdoll
const V_CANILLA_AL_CAER = 0.05; // m/s de canillas: el pie queda trabado en el peligro
const GIRO_TRONCO_AL_CAER = -1.1; // rad/s de pelvis, torso y cabeza al pasar a ragdoll
const T_FRENO_PIES_S = 0.14; // las canillas siguen frenadas este tiempo tras el contacto
const GRAVEDAD = 9.82;
const ITERACIONES_SOLVER = 30;
const K_RESORTE_CARRIL = 250; // resorte que mantiene la caída en su carril (ayuda de encuadre, no física)
const AMORT_RESORTE_CARRIL = 30;
const DT_MAX_S = 0.05;
const SEMILLA_RANSAC = 12345;
const T_REPOSO_S = 8; // con movimiento reducido: tope de segundos tras el contacto para llegar al cuadro final (reposo)
const RETRASO_CONTROLES_MS = 250; // los sliders pesados se aplican al soltar (prototipo: onchange)
const PIE = 'Ilustración con un maniquí virtual; no predice lesiones';

const DIRECCIONES = { der: 'la derecha', izq: 'la izquierda', fondo: 'el fondo', cam: 'la cámara' };
const NOMBRE = { silla: 'silla', escalera: 'escalera', marca: 'peligro detectado' };
const VELOCIDADES = [['1', 'normal'], ['0.5', 'lenta (0,5x)'], ['0.25', 'muy lenta (0,25x)']];

const coma = (n, d = 2) => n.toFixed(d).replace('.', ',');

function useRetrasado(valor, ms) {
  const [v, setV] = useState(valor);
  useEffect(() => { const t = setTimeout(() => setV(valor), ms); return () => clearTimeout(t); }, [valor, ms]);
  return v;
}

function useMenosMovimiento() {
  const consulta = '(prefers-reduced-motion: reduce)';
  const [reducido, setReducido] = useState(() => window.matchMedia(consulta).matches);
  useEffect(() => {
    const m = window.matchMedia(consulta);
    const f = () => setReducido(m.matches);
    m.addEventListener('change', f);
    return () => m.removeEventListener('change', f);
  }, []);
  return reducido;
}

export default function SimulacionPeligro({ escena, onCerrar }) {
  const lienzo = useRef(null), chipRef = useRef(null), hudRef = useRef(null);
  const api = useRef({ listo: false });
  const ctrl = useRef({});
  const [dir, setDir] = useState('der');
  const [tipo, setTipo] = useState('silla');
  const [vel, setVel] = useState('1');
  const [ang, setAng] = useState(0);
  const [cam, setCam] = useState(1.2);
  const [lejos, setLejos] = useState(7);
  const [diag, setDiag] = useState(null);
  const reducido = useMenosMovimiento();
  const camAplicada = useRetrasado(cam, RETRASO_CONTROLES_MS);
  const lejosAplicada = useRetrasado(lejos, RETRASO_CONTROLES_MS);
  // El bucle de animación lee los valores actuales desde aquí, sin recrear la escena.
  ctrl.current = { dir, tipo, vel: parseFloat(vel), ang, cam: camAplicada, camVista: cam, far: lejosAplicada };

  // ---- Todo three.js y cannon.js vive aquí; el return libera cada recurso ----
  useEffect(() => {
    let vivo = true, rid = 0;
    const E = {
      w: escena.ancho, h: escena.alto,
      fondo: 'data:image/jpeg;base64,' + escena.fondo_jpg, prof: 'data:image/png;base64,' + escena.profundidad_png,
      objetos: escena.peligros.map(p => ({ clase: p.codigo === 'silla' ? 'chair' : 'ladder', conf: p.confianza, caja: p.caja }))
    };
    const W = E.w, H = E.h;
    const HFOV = HFOV_GRADOS * Math.PI / 180, F = (W / 2) / Math.tan(HFOV / 2);
    const c = lienzo.current, chip = chipRef.current, hud = hudRef.current;
    const V = (x, y, z) => new THREE.Vector3(x, y, z);
    const renderer = new THREE.WebGLRenderer({ canvas: c, antialias: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.shadowMap.enabled = true; renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    const scene = new THREE.Scene();
    const cam = new THREE.PerspectiveCamera(2 * Math.atan((H / 2) / F) * 180 / Math.PI, W / H, 0.02, 300);
    const resize = () => renderer.setSize(c.clientWidth, c.clientWidth * H / W, false);
    resize(); window.addEventListener('resize', resize);

    scene.add(new THREE.HemisphereLight(0xffffff, 0x77778a, 0.95));
    const sol = new THREE.DirectionalLight(0xffffff, 0.75);
    sol.castShadow = true; sol.shadow.mapSize.set(2048, 2048); sol.shadow.bias = -0.0006; sol.shadow.radius = 3;
    scene.add(sol); scene.add(sol.target);

    // Materiales compartidos: se liberan una sola vez, al desmontar.
    const MAT = {
      piel: new THREE.MeshStandardMaterial({ color: 0xe6e2da, roughness: 0.85 }),
      chaleco: new THREE.MeshStandardMaterial({ color: 0xf2a900, roughness: 0.8 }),
      pant: new THREE.MeshStandardMaterial({ color: 0x37424f, roughness: 0.9 }),
      casco: new THREE.MeshStandardMaterial({ color: 0xffd23f, roughness: 0.45 }),
      bota: new THREE.MeshStandardMaterial({ color: 0x1d1d1d, roughness: 0.9 })
    };
    const MAT_P = {
      asiento: new THREE.MeshStandardMaterial({ color: 0x56626e, roughness: 0.75 }),
      metal: new THREE.MeshStandardMaterial({ color: 0x2a2d31, roughness: 0.45, metalness: 0.5 }),
      alu: new THREE.MeshStandardMaterial({ color: 0xc3c9d0, roughness: 0.35, metalness: 0.6 }),
      peldano: new THREE.MeshStandardMaterial({ color: 0xf0a000, roughness: 0.6 })
    };
    const compartidos = new Set([...Object.values(MAT), ...Object.values(MAT_P)]);
    // Libera geometrías y materiales de un subárbol (menos los compartidos).
    const liberar = raiz => raiz.traverse(o => {
      if (o.geometry) o.geometry.dispose();
      for (const m of [].concat(o.material || [])) if (!compartidos.has(m)) m.dispose();
    });

    let disp = null, DW = 0, DH = 0, texture = null;
    const img = new Image(), dimg = new Image();
    let pendientes = 2;
    const listo = () => {
      if (!vivo || --pendientes !== 0) return;
      build(); api.current.listo = true;
      if (reducido) dibujar(); else rid = requestAnimationFrame(frame);
    };
    img.onload = () => { texture = new THREE.Texture(img); texture.needsUpdate = true; listo(); };
    dimg.onload = () => {
      const cv = document.createElement('canvas'); cv.width = DW = dimg.width; cv.height = DH = dimg.height;
      const g = cv.getContext('2d'); g.drawImage(dimg, 0, 0);
      const px = g.getImageData(0, 0, DW, DH).data; disp = new Float32Array(DW * DH);
      for (let i = 0; i < disp.length; i++) disp[i] = px[i * 4] / 255;
      listo();
    };
    img.src = E.fondo; dimg.src = E.prof;

    let geoBase = null, far = 7, mesh = null, ocl = null, plane = null, obstaculoPix = null, sim = null;
    const profundidad = d => 1 / (d * (1 / 1.2 - 1 / far) + 1 / far);
    const rayo = (u, v) => V((u - W / 2) / F, -(v - H / 2) / F, -1);
    const sobrePlano = dir2 => { const t = plane.n.dot(plane.p0) / plane.n.dot(dir2); return t > 0 ? dir2.clone().multiplyScalar(t) : null; };

    let semilla = SEMILLA_RANSAC;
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
      semilla = SEMILLA_RANSAC;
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
      far = ctrl.current.far;
      [mesh, ocl].forEach(m => { if (m) scene.remove(m); });
      if (mesh) liberar(mesh);
      const NX = 191, NY = 107, pos = new Float32Array((NX + 1) * (NY + 1) * 3), uv = new Float32Array((NX + 1) * (NY + 1) * 2), dd = new Float32Array((NX + 1) * (NY + 1));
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
        if (!corte(a, b, d)) idx.push(a, d, b); if (!corte(b, d, e)) idx.push(b, d, e);
      }
      const geo = new THREE.BufferGeometry();
      geo.setAttribute('position', new THREE.BufferAttribute(pos, 3)); geo.setAttribute('uv', new THREE.BufferAttribute(uv, 2)); geo.setIndex(idx);
      mesh = new THREE.Mesh(geo, new THREE.MeshBasicMaterial({ map: texture, side: THREE.DoubleSide, depthWrite: false }));
      mesh.renderOrder = -2; scene.add(mesh);
      geoBase = geo;
      plane = ajustarSuelo(suelo);
      armarEscena();
    }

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

    function definirPeligro(t) {
      const P = [], add = (size, pos, rz, mat, wire) => P.push({ size, pos, rz: rz || 0, mat, wire });
      if (t === 'silla') {
        add([0.42, 0.045, 0.42], [0, 0.45, 0], 0, MAT_P.asiento);
        add([0.04, 0.45, 0.40], [0.19, 0.70, 0], 0, MAT_P.asiento);
        [[-1, -1], [-1, 1], [1, -1], [1, 1]].forEach(([a, b]) => add([0.04, 0.43, 0.04], [0.18 * a, 0.215, 0.18 * b], 0, MAT_P.metal));
        return { partes: P, masa: MASA_PELIGRO.silla, com: 0.42, semi: 0.21 };
      }
      if (t === 'escalera') {
        const th = 0.2297;
        [-1, 1].forEach(z => { add([0.04, 1.54, 0.04], [0.225, 0.75, 0.25 * z], th, MAT_P.alu); add([0.04, 1.54, 0.04], [-0.225, 0.75, 0.25 * z], -th, MAT_P.alu); });
        [0.3, 0.6, 0.9, 1.2].forEach(y => add([0.13, 0.03, 0.46], [0.40 - 0.35 * y / 1.5, y, 0], 0, MAT_P.alu));
        add([0.30, 0.035, 0.50], [0, 1.5, 0], 0, MAT_P.peldano);
        add([0.03, 0.03, 0.50], [-0.26, 0.6, 0], 0, MAT_P.alu);
        return { partes: P, masa: MASA_PELIGRO.escalera, com: 0.62, semi: 0.40 };
      }
      add([0.45, 0.9, 0.45], [0, 0.45, 0], 0, new THREE.LineBasicMaterial({ color: 0xffa500 }), true);
      return { partes: P, masa: MASA_PELIGRO.marca, com: 0.45, semi: 0.225 };
    }

    function crearOclusor(umbral) {
      if (ocl) { scene.remove(ocl); liberar(ocl); }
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

    function armarEscena() {
      if (sim) { scene.remove(sim.rig); liberar(sim.rig); sim = null; }
      const { dir: direccion, tipo: tipoPeligro, cam: camM } = ctrl.current;
      crearOclusor(0.3 * Math.abs(plane.n.dot(plane.p0)) / camM);
      const n = plane.n, U = n.clone();
      const entera = o => o.caja[0] > 3 && o.caja[2] < W - 3 && o.caja[3] < H - 3;
      const objeto = E.objetos.find(o => o.clase === 'chair' && entera(o)) || E.objetos.find(o => o.clase === 'chair') || E.objetos[0];
      let C = null;
      if (obstaculoPix) C = sobrePlano(rayo(obstaculoPix[0], obstaculoPix[1]));
      else if (objeto) C = sobrePlano(rayo((objeto.caja[0] + objeto.caja[2]) / 2, Math.min(objeto.caja[3], 0.80 * H)));
      if (!C) {
        chip.textContent = 'No hay peligro ubicado: haz clic en el suelo para ponerlo';
        setDiag({ vacio: true }); return;
      }

      const camH = Math.abs(n.dot(plane.p0)), u = camH / camM;
      const horiz = v => v.sub(U.clone().multiplyScalar(U.dot(v))).normalize();
      const right = horiz(V(1, 0, 0)), haciaCam = horiz(C.clone().negate());
      const D = ({ izq: right, der: right.clone().negate(), fondo: haciaCam, cam: haciaCam.clone().negate() })[direccion].clone();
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

      const world = new CANNON.World(); world.gravity.set(0, -GRAVEDAD, 0); world.solver.iterations = ITERACIONES_SOLVER;
      world.defaultContactMaterial.friction = 0.6; world.defaultContactMaterial.restitution = 0.05;
      const piso = new CANNON.Body({ mass: 0, shape: new CANNON.Plane(), collisionFilterGroup: 1, collisionFilterMask: 2 | 4 });
      piso.quaternion.setFromAxisAngle(new CANNON.Vec3(1, 0, 0), -Math.PI / 2); world.addBody(piso);
      const def = definirPeligro(tipoPeligro);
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
      world.addEventListener('preStep', () => {
        if (!sim || sim.world !== world || !sim.ragdoll) return;
        for (const k in sim.defs) { const d = sim.defs[k]; if (d.b) d.b.force.z += -d.b.mass * K_RESORTE_CARRIL * (d.b.position.z - d.z0) - d.b.mass * AMORT_RESORTE_CARRIL * d.b.velocity.z; }
      });
      const xT = -(0.51 + def.semi), tT = (-X0 + xT) / V_CAMINA, ph0 = Math.PI / 2 - 2 * Math.PI * V_CAMINA * tT / PASO;

      const defs = {
        pelvis: { m: av.pelvis, box: [0.09, 0.10, 0.17], mass: MASAS_MANIQUI.pelvis }, torso: { m: av.torso, box: [0.10, 0.225, 0.17], mass: MASAS_MANIQUI.torso }, head: { m: av.head, sph: 0.11, mass: MASAS_MANIQUI.head },
        uaL: { m: av.uaL, box: [0.04, 0.15, 0.04], mass: MASAS_MANIQUI.ua }, faL: { m: av.faL, box: [0.035, 0.14, 0.035], mass: MASAS_MANIQUI.fa },
        uaR: { m: av.uaR, box: [0.04, 0.15, 0.04], mass: MASAS_MANIQUI.ua }, faR: { m: av.faR, box: [0.035, 0.14, 0.035], mass: MASAS_MANIQUI.fa },
        thL: { m: av.thL, box: [0.06, 0.22, 0.06], mass: MASAS_MANIQUI.th }, snL: { m: av.snL, box: [0.05, 0.22, 0.05], mass: MASAS_MANIQUI.sn },
        thR: { m: av.thR, box: [0.06, 0.22, 0.06], mass: MASAS_MANIQUI.th }, snR: { m: av.snR, box: [0.05, 0.22, 0.05], mass: MASAS_MANIQUI.sn }
      };
      sim = { rig, av, defs, world, silla, caja, aro, tipo: tipoPeligro, tT, ph0, estela, nEstela: 0, t: 0, ragdoll: false, tRag: 0, last: performance.now(), U, D, C, u, right, fase: '' };
      const clase = objeto && objeto.clase === 'chair' ? 'silla' : objeto && objeto.clase === 'ladder' ? 'escalera' : objeto && objeto.clase;
      setDiag({
        obj: (objeto && !obstaculoPix ? `${clase} detectada (confianza ${objeto.conf})` : 'punto marcado por ti') + ' · modelo simulado: ' + NOMBRE[tipoPeligro],
        desde: DIRECCIONES[direccion], suelo: (plane.inliers * 100).toFixed(0)
      });
      if (reducido) { finalizar(); dibujar(); }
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
        b.velocity.set(k.startsWith('sn') ? V_CANILLA_AL_CAER : pierna ? V_PIERNA_AL_CAER : V_CAMINA, 0, 0);
        if (k === 'torso' || k === 'head' || k === 'pelvis') b.angularVelocity.set(0, 0, GIRO_TRONCO_AL_CAER);
        world.addBody(b); d.b = b; d.z0 = p.z;
      }
      rig.attach(av.pelvis); for (const k in defs) rig.attach(defs[k].m);
      const A = (a, b, pa, pb, ax, ang2, tw) => world.addConstraint(new CANNON.ConeTwistConstraint(defs[a].b, defs[b].b, { pivotA: new CANNON.Vec3(...pa), pivotB: new CANNON.Vec3(...pb), axisA: new CANNON.Vec3(...ax[0]), axisB: new CANNON.Vec3(...ax[1]), angle: ang2, twistAngle: tw }));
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

    let ultimo = '';
    // Un paso de la simulación de `dt` segundos (ya multiplicado por la velocidad).
    function paso(dt, now) {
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
        if (tr < T_FRENO_PIES_S) { for (const k of ['snL', 'snR']) { const b = sim.defs[k].b; b.velocity.x = Math.min(b.velocity.x, V_CANILLA_AL_CAER); } }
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
      if (txt !== ultimo) { chip.textContent = txt; ultimo = txt; }
      hud.textContent = `Simulación física (cannon.js)\nFase: ${sim.fase}\nTiempo: ${t.toFixed(1)} s\nManiquí: ${coma(ALTO_MANIQUI_M, 1)} m · ${V_CAMINA} m/s`;
    }

    // Movimiento reducido: avanza la simulación hasta el reposo, sin animación, y deja el cuadro final.
    function finalizar() {
      const pasos = Math.ceil((sim.tT + T_REPOSO_S) * 60);
      for (let i = 0; i < pasos; i++) { paso(1 / 60, 0); if (sim.fase === 'En reposo') break; }
    }

    function dibujar() {
      const angulo = ctrl.current.ang * Math.PI / 180;
      const piv = sim ? sim.C.clone() : V(0, 0, -3);
      const qy = new THREE.Quaternion().setFromAxisAngle(V(0, 1, 0), angulo);
      cam.position.copy(V(0, 0, 0).sub(piv).applyQuaternion(qy).add(piv)); cam.quaternion.copy(qy);
      renderer.render(scene, cam);
    }

    function frame(now) {
      rid = requestAnimationFrame(frame);
      if (sim) {
        const dt = Math.min(DT_MAX_S, (now - sim.last) / 1000) * ctrl.current.vel; sim.last = now;
        paso(dt, now);
      }
      dibujar();
    }

    const rc = new THREE.Raycaster();
    const alClic = e => {
      if (!plane) return;
      const r = c.getBoundingClientRect(), nx = ((e.clientX - r.left) / r.width) * 2 - 1, ny = -((e.clientY - r.top) / r.height) * 2 + 1;
      rc.setFromCamera({ x: nx, y: ny }, cam); const d = rc.ray.direction, o = rc.ray.origin;
      const t = plane.n.dot(plane.p0.clone().sub(o)) / plane.n.dot(d); if (!(t > 0)) return;
      const P = o.clone().addScaledVector(d, t), dir2 = P.clone().normalize();
      obstaculoPix = [F * dir2.x / -dir2.z + W / 2, -F * dir2.y / -dir2.z + H / 2]; armarEscena();
    };
    c.addEventListener('click', alClic);

    api.current = {
      listo: false,
      armar: () => { if (api.current.listo) { armarEscena(); if (reducido) dibujar(); } },
      reconstruir: () => { if (api.current.listo) { build(); if (reducido) dibujar(); } },
      dibujar: () => { if (api.current.listo && reducido) dibujar(); }
    };

    return () => {
      vivo = false;
      cancelAnimationFrame(rid);
      api.current = { listo: false };
      window.removeEventListener('resize', resize);
      c.removeEventListener('click', alClic);
      img.onload = dimg.onload = null;
      if (sim) { scene.remove(sim.rig); liberar(sim.rig); sim = null; }
      if (mesh) liberar(mesh);
      if (ocl) liberar(ocl);
      geoBase = null;
      if (texture) texture.dispose();
      Object.values(MAT).forEach(m => m.dispose());
      Object.values(MAT_P).forEach(m => m.dispose());
      sol.shadow.map?.dispose();
      scene.clear();
      renderer.dispose();
      renderer.forceContextLoss();
    };
  }, [escena, reducido]);

  // ---- Controles: cada cambio rearma lo que corresponde, sin recrear el renderizador ----
  useEffect(() => { api.current.armar?.(); }, [dir, tipo, camAplicada]);
  useEffect(() => { api.current.reconstruir?.(); }, [lejosAplicada]);
  useEffect(() => { api.current.dibujar?.(); }, [ang]);

  return (
    <section className="simpel" aria-label="Simulación del peligro">
      <style>{CSS}</style>
      <div className="simpel-barra">
        <button type="button" onClick={() => api.current.armar?.()}>Repetir</button>
        <label>Llega de
          <select value={dir} onChange={e => setDir(e.target.value)}>
            {Object.entries(DIRECCIONES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select></label>
        <label>Peligro
          <select value={tipo} onChange={e => setTipo(e.target.value)}>
            <option value="silla">silla (modelo 3D)</option>
            <option value="escalera">escalera (modelo 3D)</option>
            <option value="marca">solo marcar lo detectado</option>
          </select></label>
        <label>Velocidad
          <select value={vel} onChange={e => setVel(e.target.value)}>
            {VELOCIDADES.map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select></label>
        <label>Girar vista
          <input type="range" min="-12" max="12" step="1" value={ang} onChange={e => setAng(+e.target.value)} /></label>
        <label>Altura de la cámara
          <input type="range" min="0.4" max="2.5" step="0.05" value={cam} onChange={e => setCam(+e.target.value)} />
          <span>{coma(cam)} m</span></label>
        <label>Escala de profundidad
          <input type="range" min="3" max="14" step="0.5" value={lejos} onChange={e => setLejos(+e.target.value)} /></label>
        {onCerrar && <button type="button" className="simpel-cerrar" onClick={onCerrar}>Cerrar</button>}
      </div>
      <div className="simpel-caja" style={{ maxWidth: `calc((100vh - 230px) * ${escena.ancho / escena.alto})` }}>
        <div className="simpel-escena" style={{ aspectRatio: `${escena.ancho} / ${escena.alto}` }}>
          <canvas ref={lienzo} aria-label="Simulación 3D de un maniquí que tropieza con el peligro detectado" />
          <div className="simpel-chip" ref={chipRef} role="status" aria-live="off" />
          <div className="simpel-hud" ref={hudRef} />
        </div>
        <p className="simpel-pie" role="note">{PIE}</p>
      </div>
      <p className="simpel-diag">
        {!diag ? 'Preparando la escena…' : diag.vacio ? 'Sin objeto detectado en el suelo.' : <>
          <b>Peligro:</b> {diag.obj}, en una zona de paso · <b>Riesgo ilustrado:</b> tropiezo y caída al mismo nivel · <b>Persona:</b> maniquí virtual que llega desde {diag.desde} · suelo: plano con {diag.suelo}% de los puntos<br />
          <span className="simpel-nota">Calibración: mueve «Altura de la cámara» hasta que el modelo tenga el tamaño de la silla real (0,9 m de alto). Clic en el suelo para ponerlo en otro lado; si lo pones junto a la silla real, ésta se verá duplicada.</span></>}
        {reducido && <><br /><span className="simpel-nota">Movimiento reducido: se muestra el cuadro final, sin animación. «Repetir» lo recalcula.</span></>}
      </p>
    </section>
  );
}

const CSS = `
.simpel { color: #222; font-size: 14px; max-width: 1100px; }
.simpel-barra { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; margin-bottom: 8px; font-size: 13px; }
.simpel-barra label { display: flex; gap: 6px; align-items: center; white-space: nowrap; }
.simpel-barra button, .simpel-barra select { font: inherit; padding: 6px 12px; border: 1px solid #999; border-radius: 8px; background: #fff; color: #222; cursor: pointer; }
.simpel-cerrar { margin-left: auto; }
.simpel-caja { border-radius: 12px; overflow: hidden; background: #222; }
.simpel-escena { position: relative; width: 100%; }
.simpel-escena canvas { width: 100%; height: 100%; display: block; cursor: crosshair; }
.simpel-chip { position: absolute; top: 10px; left: 10px; background: #fcebeb; color: #791f1f; padding: 8px 12px; border-radius: 8px; font-weight: 500; font-size: 14px; }
.simpel-chip:empty, .simpel-hud:empty { display: none; }
.simpel-hud { position: absolute; top: 10px; right: 10px; background: rgba(0,0,0,.55); color: #fff; padding: 8px 12px; border-radius: 8px; font-size: 12px; line-height: 1.5; max-width: 270px; white-space: pre-line; }
.simpel-pie { margin: 0; padding: 8px 12px; background: #111; color: #fff; font-size: 13px; font-weight: 600; text-align: center; }
.simpel-diag { font-size: 13px; color: #555; margin-top: 8px; line-height: 1.5; }
.simpel-nota { color: #777; }
`;
