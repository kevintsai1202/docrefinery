import { Html, OrbitControls } from '@react-three/drei'
import { Canvas, type ThreeEvent, useFrame } from '@react-three/fiber'
import React, { useEffect, useMemo, useRef, useState } from 'react'
import * as THREE from 'three'
import { edgePositions, type GraphEdge, type GraphNode, KINDS, type Vec3 } from '@/lib/insight'

/**
 * 圖譜 3D 場景：力導向版面的節點（依種類上色、連線越多越大）與連線。
 * 點節點選取：選取的節點與相連節點放大並顯示名稱，其他變淡；勾選查數值的節點加光環。
 * 可拖曳旋轉、滾輪縮放；沒有選取時緩慢自轉。
 */
export function GraphScene({
  nodes,
  edges,
  positions,
  selected,
  focus = null,
  picked,
  onSelect,
  dark,
}: {
  nodes: GraphNode[]
  edges: GraphEdge[]
  positions: Map<string, Vec3>
  selected: string | null
  /** 聚焦範圍（議題、文件、子項）；範圍外的節點變淡、連線變暗 */
  focus?: Set<string> | null
  /** 已勾選查數值的節點 id */
  picked: Set<string>
  onSelect: (id: string) => void
  dark: boolean
}) {
  const [hover, setHover] = useState<number | null>(null)
  /** 進場散開動畫的進度（0→1）：放在場景層，切換種類或議題時節點重建也不會重新散開。 */
  const intro = useRef(0)
  /** 版面半徑（取第 90 百分位，少數離群節點不會把主體擠成一小團）：決定鏡頭距離。 */
  const radius = useMemo(() => {
    const rs = [...positions.values()].map((p) => Math.hypot(...p)).sort((a, b) => a - b)
    return Math.max(10, rs[Math.floor(rs.length * 0.9)] ?? 10)
  }, [positions])
  /** 每個節點的連線數（決定大小）與選取節點的鄰居。 */
  const degree = useMemo(() => {
    const m = new Map<string, number>()
    for (const e of edges) {
      m.set(e.src, (m.get(e.src) ?? 0) + 1)
      m.set(e.dst, (m.get(e.dst) ?? 0) + 1)
    }
    return m
  }, [edges])
  const near = useMemo(() => {
    const s = new Set<string>()
    if (!selected) return s
    for (const e of edges) {
      if (e.src === selected) s.add(e.dst)
      if (e.dst === selected) s.add(e.src)
    }
    return s
  }, [edges, selected])
  /** 突顯範圍：有選取時是選取與相連節點；只有聚焦時是聚焦範圍；都沒有為 null。 */
  const lit = useMemo(() => (selected ? new Set([selected, ...near]) : (focus ?? null)), [selected, near, focus])
  /** 顯示名稱的節點：選取與相連節點；只有聚焦時顯示議題與文件。 */
  const labelled = nodes.filter((n) =>
    selected ? n.id === selected || near.has(n.id) : Boolean(focus?.has(n.id) && (n.kind === 'TOPIC' || n.kind === 'DOCUMENT')),
  )
  const at = (id: string) => new THREE.Vector3(...(positions.get(id) ?? [0, 0, 0]))

  return (
    <Canvas camera={{ position: [0, 0, radius * 1.9], fov: 50, far: radius * 30 }} dpr={[1, 2]} aria-label="圖譜">
      <color attach="background" args={[dark ? '#09090b' : '#fafafa']} />
      <ambientLight intensity={1.1} />
      <directionalLight position={[10, 10, 10]} intensity={1.2} />
      <Edges edges={edges} positions={positions} lit={lit} dark={dark} />
      <Nodes
        nodes={nodes}
        positions={positions}
        degree={degree}
        selected={selected}
        near={near}
        lit={lit}
        intro={intro}
        onHover={setHover}
        onSelect={(i) => onSelect(nodes[i].id)}
      />
      {[...picked].filter((id) => positions.has(id)).map((id) => (
        <PickRing key={id} position={at(id)} />
      ))}
      {labelled.map((n) => (
        <Html key={n.id} position={at(n.id)} style={{ pointerEvents: 'none' }} zIndexRange={[5, 0]}>
          <span
            className="block max-w-40 -translate-x-1/2 translate-y-2 truncate rounded bg-background/80 px-1.5 text-[11px] whitespace-nowrap text-foreground shadow-sm"
            style={{ borderLeft: `3px solid ${KINDS[n.kind]?.color ?? '#888'}` }}
          >
            {n.label}
          </span>
        </Html>
      ))}
      {hover != null && nodes[hover] && (
        <Html position={at(nodes[hover].id)} style={{ pointerEvents: 'none' }} zIndexRange={[10, 0]}>
          <div className="w-56 -translate-x-1/2 -translate-y-[calc(100%+12px)] rounded-lg border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-lg">
            <p className="font-medium" style={{ color: KINDS[nodes[hover].kind]?.color }}>
              {KINDS[nodes[hover].kind]?.label ?? nodes[hover].kind}
            </p>
            <p className="line-clamp-3">{nodes[hover].label}</p>
            <p className="text-muted-foreground">連線 {degree.get(nodes[hover].id) ?? 0}</p>
          </div>
        </Html>
      )}
      <OrbitControls makeDefault enableDamping autoRotate={!selected} autoRotateSpeed={0.5} />
    </Canvas>
  )
}

/** 所有連線畫成一組線段（數百條也順）；有選取時與選取節點相連的線加亮。 */
function Edges({ edges, positions, lit, dark }: { edges: GraphEdge[]; positions: Map<string, Vec3>; lit: Set<string> | null; dark: boolean }) {
  const all = useMemo(() => edgePositions(edges, positions), [edges, positions])
  /** 突顯範圍內的連線（兩端都在範圍內）加亮。 */
  const hot = useMemo(
    () => (lit ? edgePositions(edges.filter((e) => lit.has(e.src) && lit.has(e.dst)), positions) : new Float32Array()),
    [edges, positions, lit],
  )
  const selected = lit
  return (
    <>
      <lineSegments key={`all-${all.length}`}>
        <bufferGeometry>
          <bufferAttribute attach="attributes-position" args={[all, 3]} />
        </bufferGeometry>
        <lineBasicMaterial color={dark ? '#52525b' : '#a1a1aa'} transparent opacity={selected ? 0.15 : 0.45} />
      </lineSegments>
      {hot.length > 0 && (
        <lineSegments key={`hot-${hot.length}-${hot[0] ?? 0}-${hot[hot.length - 1] ?? 0}`}>
          <bufferGeometry>
            <bufferAttribute attach="attributes-position" args={[hot, 3]} />
          </bufferGeometry>
          <lineBasicMaterial color={dark ? '#a5b4fc' : '#4f46e5'} />
        </lineSegments>
      )}
    </>
  )
}

/** 以 InstancedMesh 畫所有節點；進場時從中心散開，選取與鄰居放大、其他變淡。 */
function Nodes({
  nodes,
  positions,
  degree,
  selected,
  near,
  lit,
  intro,
  onHover,
  onSelect,
}: {
  nodes: GraphNode[]
  positions: Map<string, Vec3>
  degree: Map<string, number>
  selected: string | null
  near: Set<string>
  /** 突顯範圍（null＝全部正常顯示） */
  lit: Set<string> | null
  /** 進場動畫進度（由場景保存，只在第一次進入時從 0 開始） */
  intro: React.RefObject<number>
  onHover: (i: number | null) => void
  onSelect: (i: number) => void
}) {
  const mesh = useRef<THREE.InstancedMesh>(null)
  const dummy = useMemo(() => new THREE.Object3D(), [])

  useEffect(() => {
    if (mesh.current) mesh.current.boundingSphere = null
  }, [nodes, positions])

  useEffect(() => {
    const m = mesh.current
    if (!m) return
    const c = new THREE.Color()
    nodes.forEach((n, i) => {
      c.set(KINDS[n.kind]?.color ?? '#888888')
      if (lit && !lit.has(n.id)) c.lerp(new THREE.Color('#888888'), 0.75)
      m.setColorAt(i, c)
    })
    if (m.instanceColor) m.instanceColor.needsUpdate = true
  }, [nodes, lit])

  useFrame((_, delta) => {
    const m = mesh.current
    if (!m) return
    intro.current = Math.min(1, intro.current + delta * 0.7)
    const t = 1 - Math.pow(1 - intro.current, 3)
    nodes.forEach((n, i) => {
      const p = positions.get(n.id) ?? [0, 0, 0]
      const base = 2 + Math.min(5, Math.sqrt(degree.get(n.id) ?? 0) * 0.8)
      const size = n.id === selected ? base * 1.8 : near.has(n.id) ? base * 1.3 : lit && !lit.has(n.id) ? base * 0.6 : base
      dummy.position.set(p[0] * t, p[1] * t, p[2] * t)
      dummy.scale.setScalar(size)
      dummy.updateMatrix()
      m.setMatrixAt(i, dummy.matrix)
    })
    m.instanceMatrix.needsUpdate = true
    // 點擊判定用包圍球：進場動畫期間持續重算（同向量空間）
    if (intro.current < 1 || m.boundingSphere == null) m.computeBoundingSphere()
  })

  return (
    <instancedMesh
      key={nodes.length}
      ref={mesh}
      args={[undefined, undefined, nodes.length]}
      onPointerMove={(e: ThreeEvent<PointerEvent>) => {
        e.stopPropagation()
        onHover(e.instanceId ?? null)
      }}
      onPointerOut={() => onHover(null)}
      onClick={(e: ThreeEvent<MouseEvent>) => {
        e.stopPropagation()
        if (e.instanceId != null) onSelect(e.instanceId)
      }}
    >
      <sphereGeometry args={[1, 16, 16]} />
      <meshStandardMaterial roughness={0.35} metalness={0.1} />
    </instancedMesh>
  )
}

/** 已勾選查數值的節點：面向鏡頭的深色光環。 */
function PickRing({ position }: { position: THREE.Vector3 }) {
  const ring = useRef<THREE.Mesh>(null)
  useFrame(({ camera }) => ring.current?.quaternion.copy(camera.quaternion))
  return (
    <mesh ref={ring} position={position}>
      <ringGeometry args={[4, 5, 40]} />
      <meshBasicMaterial color="#f59e0b" side={THREE.DoubleSide} />
    </mesh>
  )
}
