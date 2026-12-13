import { useMemo, useState } from 'react'
import { AlertTriangle, Box, ChevronDown, ChevronRight, File, Home, Layers, Monitor, Search, Smartphone, Tablet, Type, X } from 'lucide-react'
import { flattenNodes } from '../../lib/workspace.js'

const platformLabel = {
  DESKTOP_WEB: 'Desktop',
  TABLET_WEB: 'Tablet',
  MOBILE_WEB: 'Mobile Web',
  MOBILE_APP: 'Mobile App',
}

function PlatformIcon({ platform }) {
  if (platform === 'MOBILE_APP' || platform === 'MOBILE_WEB') return <Smartphone size={14} />
  if (platform === 'TABLET_WEB') return <Tablet size={14} />
  return <Monitor size={14} />
}

export default function LayersTree({ tree, screens, selected, selectedPage, onSelect, onSelectPage, onClose }) {
  const [tab, setTab] = useState('Pages')
  const [query, setQuery] = useState('')
  const [collapsed, setCollapsed] = useState(new Set())
  const rows = useMemo(() => flattenNodes(tree), [tree])
  const matches = rows.filter(({ node }) => `${node.name} ${node.id}`.toLowerCase().includes(query.toLowerCase()))
  const candidates = matches
  const canvases = rows.filter(({ node }) => node.type === 'CANVAS')
  const fallbackPages = (canvases.length ? canvases : rows.filter(({ node, depth }) => node.type === 'FRAME' && depth <= 2)).filter(({ node }) => `${node.name} ${node.id}`.toLowerCase().includes(query.toLowerCase()))
  const detectedScreens = (screens?.screens || []).filter(item => `${item.name} ${item.pageName} ${item.id}`.toLowerCase().includes(query.toLowerCase()))
  const skippedFrames = screens?.skippedFrames || []
  const components = rows.filter(({ node }) => ['COMPONENT', 'COMPONENT_SET'].includes(node.type))
  const hidden = new Set()
  if (!query) {
    let hiddenDepth = Infinity
    for (const { node, depth } of rows) {
      if (depth > hiddenDepth) hidden.add(node.id)
      else hiddenDepth = collapsed.has(node.id) ? depth : Infinity
    }
  }
  function toggle(id) { setCollapsed(current => { const next = new Set(current); next.has(id) ? next.delete(id) : next.add(id); return next }) }
  const activeScreenId = selectedPage || selected
  return <aside className="we-layers" aria-label="Pages và Layers">
    <div className="we-panel-tabs">{['Pages', 'Layers'].map(value => <button type="button" key={value} className={tab === value ? 'is-active' : ''} onClick={() => setTab(value)}>{value === 'Pages' && screens?.screens?.length > 1 ? `Screens (${screens.screens.length})` : value}</button>)}<button className="we-icon we-close-panel" type="button" aria-label="Đóng layers" onClick={onClose}><X size={16} /></button></div>
    <label className="we-search"><Search size={14} /><input value={query} onChange={e => setQuery(e.target.value)} placeholder={tab === 'Pages' ? 'Search pages...' : 'Search layers...'} aria-label={tab === 'Pages' ? 'Tìm page' : 'Tìm layer'} /></label>
    {tab === 'Pages' && <><div className="we-pages-list">
      {detectedScreens.length > 0
        ? detectedScreens.map((screen, index) => <button type="button" key={screen.id} className={`we-screen-item ${activeScreenId === screen.id || (!activeScreenId && index === 0) ? 'is-selected' : ''}`} onClick={() => (onSelectPage || onSelect)(screen.id)} title={`${screen.name} (${screen.width}x${screen.height})`}>
            <PlatformIcon platform={screen.platform} />
            <span className="we-screen-meta">
              <strong>{screen.name}</strong>
              <small>{platformLabel[screen.platform] || screen.platform} · {Math.round(screen.width)}×{Math.round(screen.height)}</small>
            </span>
          </button>)
        : fallbackPages.map(({ node }, index) => <button type="button" key={node.id} className={selected === node.id || (!selected && index === 0) ? 'is-selected' : ''} onClick={() => (onSelectPage || onSelect)(node.id)} title={node.name}>{index === 0 ? <Home size={15} /> : <File size={15} />}<span>{node.name}</span></button>)}
      {!detectedScreens.length && !fallbackPages.length && <p className="we-panel-empty">{tree ? 'Không tìm thấy page.' : 'Chưa có thiết kế.'}</p>}
    </div>
    {skippedFrames.length > 0 && <section className="we-skipped-frames" aria-label="Frame bỏ qua">
      <h3><AlertTriangle size={13} />Frame không xuất trang ({skippedFrames.length})</h3>
      <ul>{skippedFrames.map(item => <li key={item.id} title={item.reason}><strong>{item.name}</strong><span>{item.reason}</span></li>)}</ul>
    </section>}
    {components.length > 0 && <section className="we-component-list"><h3><Box size={14} />Components</h3>{components.map(({ node }) => <button key={node.id} onClick={() => onSelect(node.id)}><Box size={14} /><span>{node.name}</span></button>)}</section>}</>}
    {tab === 'Layers' && <div className="we-tree" role="list" aria-label="Cây thiết kế">{candidates.filter(({ node }) => !hidden.has(node.id)).map(({ node, depth }) => <div key={node.id} role="listitem" className={`we-node ${selected === node.id ? 'is-selected' : ''}`} style={{ paddingLeft: 8 + Math.min(depth, 8) * 12 }}>
      {node.children?.length ? <button type="button" className="we-tree-toggle" aria-label={`${collapsed.has(node.id) ? 'Mở' : 'Thu gọn'} ${node.name}`} onClick={() => toggle(node.id)}>{collapsed.has(node.id) ? <ChevronRight size={12} /> : <ChevronDown size={12} />}</button> : <span className="we-tree-spacer" />}
      <button className="we-node-label" type="button" title={`${node.name} (${node.id})`} onClick={() => onSelect(node.id)}>{node.type === 'TEXT' ? <Type size={13} /> : node.type === 'FRAME' ? <File size={13} /> : <Layers size={13} />}<span>{node.name || node.type}</span></button>
    </div>)}{!tree && <p className="we-panel-empty">Chưa có thiết kế.</p>}{tree && !candidates.length && <p className="we-panel-empty">Không tìm thấy layer.</p>}</div>}
    <div className="we-panel-foot">{rows.length} nodes · {tab === 'Pages' ? 'Chọn màn hình để preview & xem code' : 'DesignNode'}</div>
  </aside>
}
