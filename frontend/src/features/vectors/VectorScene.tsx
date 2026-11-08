import { Html, Line, OrbitControls } from '@react-three/drei'
import { Canvas, type ThreeEvent, useFrame } from '@react-three/fiber'
import { useEffect, useMemo, useRef, useState } from 'react'
import * as THREE from 'three'
import type { Neighbor, VectorPoint } from '@/lib/admin'

/** 座標放大倍數（後端座標在 [-1, 1]）。 */
const SCALE = 6

/** 文件配色（依文件分色）。 */
export const DOC_COLORS = ['#6366f1', '#10b981', '#f59e0b', '#ec4899', '#0ea5e9', '#8b5cf6', '#ef4444', '#14b8a6', '#84cc16', '#f97316']

/**
 * 向量空間 3D 場景：每個切塊一顆球（依文件上色），選取的切塊放大並與 k 近鄰連線（線越亮越相似），
 * 可拖曳旋轉、滾輪縮放；沒有互動時緩慢自轉。
 */
export function VectorScene({
  points,
  colorOf,
  selected,
  neighbors,
  onSelect,
  dark,
  focusDoc = null,
  linked = null,
}: {
  points: VectorPoint[]
  colorOf: (p: VectorPoint) => string
  selected: string | null
  neighbors: Neighbor[]
  onSelect: (chunkId: string) => void
  dark: boolean
  /** 聚焦的文件：其他文件的點變淡變小（座標不變，看得出這份文件在整個專案中的位置） */
  focusDoc?: string | null
  /** 從其他頁面連結過來的切塊（例如查詢引用的表格、圖片）：加脈動光環與「從這裡來」標籤 */
  linked?: { chunkId: string; label: string } | null
}) {
  const [hover, setHover] = useState<number | null>(null)
  const index = useMemo(() => new Map(points.map((p, i) => [p.chunkId, i])), [points])
  const center = useMemo(() => medianCenter(points), [points])
  const pos = (p: VectorPoint) => new THREE.Vector3((p.x - center[0]) * SCALE, (p.y - center[1]) * SCALE, (p.z - center[2]) * SCALE)
  const sel = selected != null ? points[index.get(selected) ?? -1] : undefined
  const neighborSet = useMemo(() => new Set(neighbors.map((n) => n.chunkId)), [neighbors])

  return (
    <Canvas camera={{ position: [0, 0, 11], fov: 50 }} dpr={[1, 2]} aria-label="向量空間">
      <color attach="background" args={[dark ? '#09090b' : '#fafafa']} />
      <ambientLight intensity={1.1} />
      <directionalLight position={[10, 10, 10]} intensity={1.2} />
      <Points
        points={points}
        colorOf={colorOf}
        selected={selected}
        neighborSet={neighborSet}
        focusDoc={focusDoc}
        center={center}
        onHover={setHover}
        onSelect={(i) => onSelect(points[i].chunkId)}
      />
      {sel &&
        neighbors.map((n) => {
          const i = index.get(n.chunkId)
          if (i == null) return null
          return (
            <Line
              key={n.chunkId}
              points={[pos(sel), pos(points[i])]}
              color={dark ? '#a5b4fc' : '#4f46e5'}
              lineWidth={1 + n.similarity * 2.5}
              transparent
              opacity={0.25 + n.similarity * 0.7}
            />
          )
        })}
      {linked && index.has(linked.chunkId) && (
        <LinkedMarker position={pos(points[index.get(linked.chunkId)!])} />
      )}
      {hover != null && points[hover] && (
        <Html position={pos(points[hover])} style={{ pointerEvents: 'none' }} zIndexRange={[10, 0]}>
          <div className="w-64 -translate-x-1/2 -translate-y-[calc(100%+12px)] rounded-lg border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-lg">
            <p className="truncate font-medium">{points[hover].sourceName}</p>
            <p className="text-muted-foreground">
              p.{points[hover].pageFrom}
              {points[hover].heading ? `・${points[hover].heading}` : ''}
            </p>
            <p className="mt-1 line-clamp-3">{points[hover].snippet}</p>
          </div>
        </Html>
      )}
      <OrbitControls makeDefault enableDamping autoRotate={!selected} autoRotateSpeed={0.4} />
    </Canvas>
  )
}

/** 連結過來的點：面向鏡頭的琥珀色脈動光環（文字標籤在頁面上，3D 裡的 HTML 標籤會被畫布遮住）。 */
function LinkedMarker({ position }: { position: THREE.Vector3 }) {
  const ring = useRef<THREE.Mesh>(null)
  useFrame(({ clock, camera }) => {
    const r = ring.current
    if (!r) return
    r.quaternion.copy(camera.quaternion)
    const t = (clock.getElapsedTime() % 1.6) / 1.6
    r.scale.setScalar(0.35 + t * 0.5)
    ;(r.material as THREE.MeshBasicMaterial).opacity = 0.9 * (1 - t)
  })
  return (
    <group position={position}>
      <mesh ref={ring}>
        <ringGeometry args={[0.8, 1, 48]} />
        <meshBasicMaterial color="#f59e0b" transparent depthWrite={false} side={THREE.DoubleSide} />
      </mesh>
      <mesh>
        <ringGeometry args={[0.32, 0.4, 48]} />
        <meshBasicMaterial color="#f59e0b" side={THREE.DoubleSide} />
      </mesh>
    </group>
  )
}

/** 以 InstancedMesh 畫所有點（數千點也順）；選取與近鄰放大。 */
function Points({
  points,
  colorOf,
  selected,
  neighborSet,
  focusDoc,
  center,
  onHover,
  onSelect,
}: {
  points: VectorPoint[]
  colorOf: (p: VectorPoint) => string
  selected: string | null
  neighborSet: Set<string>
  focusDoc: string | null
  center: [number, number, number]
  onHover: (i: number | null) => void
  onSelect: (i: number) => void
}) {
  const mesh = useRef<THREE.InstancedMesh>(null)
  const dummy = useMemo(() => new THREE.Object3D(), [])
  /** 進場動畫的進度（0→1，點從中心散開）。 */
  const intro = useRef(0)

  useEffect(() => {
    intro.current = 0
    if (mesh.current) mesh.current.boundingSphere = null
  }, [points])

  // 顏色：選取的切塊白色描邊感（亮色）、其他依文件；有選取時非近鄰變淡
  useEffect(() => {
    const m = mesh.current
    if (!m) return
    const c = new THREE.Color()
    points.forEach((p, i) => {
      c.set(colorOf(p))
      const key = p.chunkId === selected || neighborSet.has(p.chunkId)
      if (selected && !key) c.lerp(new THREE.Color('#888888'), 0.7)
      else if (focusDoc && p.documentId !== focusDoc && !key) c.lerp(new THREE.Color('#888888'), 0.8)
      m.setColorAt(i, c)
    })
    if (m.instanceColor) m.instanceColor.needsUpdate = true
  }, [points, colorOf, selected, neighborSet, focusDoc])

  useFrame((_, delta) => {
    const m = mesh.current
    if (!m) return
    intro.current = Math.min(1, intro.current + delta * 0.8)
    const t = 1 - Math.pow(1 - intro.current, 3)
    points.forEach((p, i) => {
      const dim = focusDoc != null && p.documentId !== focusDoc
      const size = p.chunkId === selected ? 0.28 : neighborSet.has(p.chunkId) ? 0.18 : dim ? 0.06 : 0.11
      dummy.position.set((p.x - center[0]) * SCALE * t, (p.y - center[1]) * SCALE * t, (p.z - center[2]) * SCALE * t)
      dummy.scale.setScalar(size)
      dummy.updateMatrix()
      m.setMatrixAt(i, dummy.matrix)
    })
    m.instanceMatrix.needsUpdate = true
    // 點擊判定用包圍球：InstancedMesh 會快取第一次算的值（進場動畫時所有點還在原點），
    // 不重算的話點不到任何球。進場動畫期間與點變動後重算。
    if (intro.current < 1 || m.boundingSphere == null) m.computeBoundingSphere()
  })

  return (
    <instancedMesh
      ref={mesh}
      args={[undefined, undefined, points.length]}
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

/**
 * 畫面中心：各軸取中位數。後端座標以範圍中點置中，離群的一小群點會把主要點雲擠到一邊；
 * 用中位數讓多數點落在畫面中央（只影響顯示）。
 */
export function medianCenter(points: { x: number; y: number; z: number }[]): [number, number, number] {
  if (!points.length) return [0, 0, 0]
  const med = (vs: number[]) => {
    const a = [...vs].sort((x, y) => x - y)
    const m = a.length >> 1
    return a.length % 2 ? a[m] : (a[m - 1] + a[m]) / 2
  }
  return [med(points.map((p) => p.x)), med(points.map((p) => p.y)), med(points.map((p) => p.z))]
}
