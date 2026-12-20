import { useEffect, useMemo, useState } from 'react'
import '@fontsource/inter/400.css'
import '@fontsource/inter/500.css'
import '@fontsource/inter/600.css'
import '@fontsource/inter/700.css'
import '@fontsource/inter/800.css'
import { X } from 'lucide-react'
import useSnapshotWorkspace from '../hooks/useSnapshotWorkspace.js'
import { flattenNodes, nodeAnchor } from '../lib/workspace.js'
import WorkspaceToolbar from '../components/workspace/WorkspaceToolbar.jsx'
import LayersTree from '../components/workspace/LayersTree.jsx'
import CodePanel from '../components/workspace/CodePanel.jsx'
import PropertiesPanel from '../components/workspace/PropertiesPanel.jsx'
import PreviewCanvas from '../components/workspace/PreviewCanvas.jsx'
import ImportDialog from '../components/workspace/ImportDialog.jsx'
import '../styles/public.css'
import '../styles/editor.css'
import '../styles/workspace.css'

export default function WorkspaceEditor() {
  const workspace = useSnapshotWorkspace()
  const [width, setWidth] = useState(1440)
  const [zoom, setZoom] = useState('fit')
  const [selected, setSelected] = useState(null)
  const [selectedPage, setSelectedPage] = useState(null)
  const [layersOpen, setLayersOpen] = useState(() => window.innerWidth >= 1200)
  const [mode, setMode] = useState('preview')
  const [codeOpen, setCodeOpen] = useState(false)
  const [codeHeight, setCodeHeight] = useState(300)
  const [importOpen, setImportOpen] = useState(() => new URLSearchParams(window.location.hash.split('?')[1]).get('import') === '1')
  const [exporting, setExporting] = useState(false)
  const [exportType, setExportType] = useState('AUTO')
  const [exportFrameIds, setExportFrameIds] = useState([])
  const [preview, setPreview] = useState({ key: '', state: '' })
  const rows = useMemo(() => flattenNodes(workspace.tree), [workspace.tree])
  const nodeByAnchor = useMemo(() => new Map(rows.map(({ node }) => [nodeAnchor(node.id), node])), [rows])
  const selectedNode = rows.find(({ node }) => node.id === selected)?.node
  // Trạng thái preview chỉ có hiệu lực cho đúng lần mở snapshot hiện tại (snapshotId + version).
  const previewKey = workspace.snapshot ? `${workspace.snapshot.snapshotId}:${workspace.version}` : ''
  const previewState = previewKey && preview.key === previewKey ? preview.state : 'loading'

  useEffect(() => {
    document.title = `${workspace.snapshot?.fileName || 'Workspace'} - Layoutly`
    setSelected(null)
    setSelectedPage(null)
    setExportFrameIds([])
    setCodeOpen(false)
    setMode('preview')
  }, [workspace.snapshot?.snapshotId])

  useEffect(() => {
    if (workspace.effectivePlatform === 'MOBILE_APP' || workspace.effectivePlatform === 'MOBILE_WEB') {
      setWidth(current => (current > 480 ? 390 : current))
    }
  }, [workspace.effectivePlatform, workspace.snapshot?.snapshotId])

  useEffect(() => {
    function escape(e) {
      if (e.key === 'Escape') {
        setMode('preview')
        setExporting(false)
        if (window.innerWidth < 1200) setLayersOpen(false)
      }
    }
    window.addEventListener('keydown', escape)
    return () => window.removeEventListener('keydown', escape)
  }, [])

  function resize(e) {
    e.preventDefault()
    const target = e.currentTarget
    target.setPointerCapture(e.pointerId)
    document.documentElement.classList.add('we-resizing')
    const start = e.clientY
    const initial = codeHeight
    function move(event) {
      const delta = start - event.clientY
      setCodeHeight(Math.max(150, Math.min(window.innerHeight - 220, initial + delta)))
    }
    function end() {
      document.documentElement.classList.remove('we-resizing')
      target.removeEventListener('pointermove', move)
      target.removeEventListener('pointerup', end)
      target.removeEventListener('pointercancel', end)
    }
    target.addEventListener('pointermove', move)
    target.addEventListener('pointerup', end)
    target.addEventListener('pointercancel', end)
  }

  // Bấm component dùng chung ở sidebar: mở panel code và chọn đúng file src/components/*.jsx.
  function openComponent(file) {
    workspace.setSelectedFile(file)
    setCodeOpen(true)
    setMode('code')
    if (window.innerWidth < 900) setLayersOpen(false)
  }

  function changeMode(next) {
    if (next === 'code') {
      setCodeOpen(open => {
        const nextOpen = !open
        setMode(nextOpen ? 'code' : 'preview')
        return nextOpen
      })
    } else {
      setMode(next)
      if (next === 'preview') setCodeOpen(false)
    }
    if (window.innerWidth < 900) setLayersOpen(false)
  }

  return <div className="public-app workspace-editor" id="workspace" style={{ '--we-code-height': `${codeHeight}px` }}>
    <WorkspaceToolbar workspace={workspace} width={width} setWidth={setWidth} onImport={() => setImportOpen(true)} onLayers={() => setLayersOpen(!layersOpen)} onInspector={() => setMode(mode === 'properties' ? 'preview' : 'properties')} mode={mode} codeOpen={codeOpen} onMode={changeMode} exporting={exporting} setExporting={setExporting} />
    {(workspace.error || workspace.status) && !importOpen && <div className={workspace.error ? 'we-banner we-error' : 'we-banner we-status'} role={workspace.error ? 'alert' : 'status'}>{workspace.error || workspace.status}</div>}
    {/* {exporting && <section className="we-export-menu" aria-label="Xuất dự án">{workspace.acceptedRevision && <p className="we-muted">Export accepted revision · {workspace.acceptedRevision.revisionId}</p>}<label>HTML pages<select value={exportType} onChange={e => setExportType(e.target.value)}><option value="AUTO">AUTO</option><option value="CANVAS">CANVAS</option><option value="FRAME">FRAME</option></select></label><button className="ly-button ly-button-primary" type="button" onClick={() => workspace.exportProject('HTML', exportType)} disabled={Boolean(workspace.busy) || Boolean(workspace.acceptedRevision && workspace.acceptedRevision.targetFramework !== 'HTML')}>HTML/CSS ZIP</button><button className="ly-button ly-button-quiet" type="button" onClick={() => workspace.exportProject('REACT')} disabled={Boolean(workspace.busy) || Boolean(workspace.acceptedRevision && workspace.acceptedRevision.targetFramework !== 'REACT')}>React ZIP</button><button className="ly-button ly-button-quiet" type="button" onClick={() => workspace.exportProject('REACT_NATIVE')} disabled={Boolean(workspace.busy)}>React Native (Expo) ZIP</button><button className="ly-button ly-button-quiet" type="button" onClick={workspace.saveFixture} disabled={Boolean(workspace.busy)}>Lưu test fixture</button></section>} */}
    {exporting && <section className="we-export-menu" aria-label="Xuất dự án">
      {workspace.acceptedRevision && <p className="we-muted">Export accepted revision · {workspace.acceptedRevision.revisionId}</p>}
      <div className="we-export-field">
        <span className="we-export-label" id="we-export-type-label">HTML pages</span>
      </div>
      {!workspace.acceptedRevision && <div className="we-export-scope" role="status">{exportFrameIds.length > 0 ? <><span>Chỉ xuất {exportFrameIds.length} frame đã chọn</span><button type="button" onClick={() => setExportFrameIds([])}>Bỏ chọn để tải tất cả</button></> : <span>Sẽ xuất tất cả frame · tick frame ở Layers để chọn riêng</span>}</div>}
      <button className="ly-button ly-button-quiet" type="button" onClick={() => workspace.exportProject('HTML', exportType, exportFrameIds)} disabled={Boolean(workspace.busy) || Boolean(workspace.acceptedRevision && workspace.acceptedRevision.targetFramework !== 'HTML')}>HTML/CSS ZIP</button>
      <button className="ly-button ly-button-quiet" type="button" onClick={() => workspace.exportProject('REACT', 'AUTO', exportFrameIds)} disabled={Boolean(workspace.busy) || Boolean(workspace.acceptedRevision && workspace.acceptedRevision.targetFramework !== 'REACT')}>React ZIP</button>
      <button className="ly-button ly-button-quiet" type="button" onClick={() => workspace.exportProject('REACT_NATIVE', 'AUTO', exportFrameIds)} disabled={Boolean(workspace.busy)}>React Native (Expo) ZIP</button>
    </section>}
    <main className={`we-body ${layersOpen ? '' : 'we-hide-layers'} we-mode-${mode}`}>
      {layersOpen && <LayersTree tree={workspace.tree} screens={workspace.screens} selected={selected} selectedPage={selectedPage || workspace.selectedScreenId} onSelect={setSelected} onSelectPage={id => { setSelectedPage(id); workspace.setSelectedScreenId?.(id); setSelected(id) }} onClose={() => setLayersOpen(false)} exportIds={exportFrameIds} onToggleExport={id => setExportFrameIds(current => current.includes(id) ? current.filter(item => item !== id) : [...current, id])} onClearExport={() => setExportFrameIds([])} sharedComponents={workspace.sharedComponents} activeFile={workspace.selectedFile} onOpenComponent={openComponent} />}
      <div className={`we-center ${codeOpen ? '' : 'we-code-collapsed'}`}>
        <PreviewCanvas snapshot={workspace.snapshot} version={workspace.version} width={width} setWidth={setWidth} zoom={zoom} setZoom={setZoom} selected={selected} selectedPage={selectedPage || workspace.selectedScreenId} nodeByAnchor={nodeByAnchor} onSelect={setSelected} revision={workspace.viewRevision} platform={workspace.effectivePlatform} onPreviewState={(key, state) => setPreview({ key, state })} emptyAction={!workspace.busy && <button type="button" className="ly-button ly-button-primary" onClick={() => setImportOpen(true)}>Import Figma</button>} />
        {mode === 'properties' && <aside className="we-properties-drawer" aria-label="Node properties"><div className="we-drawer-heading"><strong>Properties</strong><button className="we-icon" title="Đóng properties" onClick={() => setMode('preview')}><X size={16} /></button></div><PropertiesPanel node={selectedNode} /></aside>}
        {codeOpen && <><div className="we-code-resizer" role="separator" aria-label="Thay đổi chiều cao code" aria-orientation="horizontal" tabIndex={0} onPointerDown={resize} onKeyDown={e => { if (['ArrowUp', 'ArrowDown'].includes(e.key)) { e.preventDefault(); setCodeHeight(h => Math.max(150, Math.min(window.innerHeight - 220, h + (e.key === 'ArrowUp' ? 20 : -20)))) } }} /><CodePanel workspace={workspace} onCollapse={() => { setCodeOpen(false); setMode('preview') }} /></>}
      </div>
    </main>
    {importOpen && <ImportDialog workspace={workspace} previewState={previewState} onClose={() => setImportOpen(false)} />}
  </div>
}