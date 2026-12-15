import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { ExternalLink, Monitor, MousePointer2, Play, RefreshCw, Smartphone, Tablet } from 'lucide-react'
import { nodeAnchor } from '../../lib/workspace.js'

const MOBILE_DEVICES = [
  { id: 'iphone15', label: 'iPhone 15 Pro', width: 393, height: 852 },
  { id: 'iphone14', label: 'iPhone 14', width: 390, height: 844 },
  { id: 'iphoneSE', label: 'iPhone SE', width: 375, height: 667 },
  { id: 'pixel8', label: 'Pixel 8', width: 412, height: 915 },
  { id: 'iphoneMax', label: 'iPhone 15 Pro Max', width: 430, height: 932 },
]

export function preparePreview(html, baseURL, nonce) {
  const document = new DOMParser().parseFromString(html, 'text/html')
  document.querySelectorAll('base').forEach(element => element.remove())
  const base = document.createElement('base')
  base.href = baseURL
  document.head.prepend(base)
  if (document.head.querySelector('style')) document.querySelectorAll('link[rel="stylesheet"][href="styles.css"]').forEach(element => element.remove())
  const style = document.createElement('style')
  style.textContent = '.layoutly-selected{outline:2px solid #258bf7!important;outline-offset:2px!important}html,body{scrollbar-width:none;-ms-overflow-style:none}html::-webkit-scrollbar,body::-webkit-scrollbar{display:none}'
  document.head.append(style)
  const script = document.createElement('script')
  // The nonce scopes UI messages to this isolated frame; no design text is interpolated.
  script.textContent = `(()=>{const nonce=${JSON.stringify(nonce)};let inspect=true;const send=(type,id)=>parent.postMessage({type,nonce,id},'*');addEventListener('error',e=>send('layoutly-preview-error',e.message));addEventListener('unhandledrejection',e=>send('layoutly-preview-error',String(e.reason?.message||e.reason))); document.addEventListener('click',e=>{if(!inspect)return;const node=e.target.closest('.figma-node[id]');if(node){e.preventDefault();e.stopImmediatePropagation();send('layoutly-select',node.id)}},true);addEventListener('message',e=>{if(e.source!==parent||e.data?.nonce!==nonce)return;if(e.data.type==='layoutly-mode'){inspect=e.data.inspect===true;return}if(e.data.type!=='layoutly-highlight')return;document.querySelectorAll('.layoutly-selected').forEach(n=>n.classList.remove('layoutly-selected'));const node=document.getElementById(e.data.id);if(node){node.classList.add('layoutly-selected');node.scrollIntoView({block:'nearest',inline:'nearest'})}send('layoutly-highlight-result',node?e.data.id:null)});})();`
  document.body.append(script)
  return '<!doctype html>' + document.documentElement.outerHTML
}

export default function PreviewCanvas({ snapshot, version, width, setWidth, zoom, setZoom, selected, selectedPage, nodeByAnchor, onSelect, revision, platform = 'DESKTOP_WEB', onPreviewState, emptyAction }) {
  const host = useRef(null)
  const frame = useRef(null)
  const [availableWidth, setAvailableWidth] = useState(600)
  const [availableHeight, setAvailableHeight] = useState(720)
  const [html, setHtml] = useState('')
  const [htmlKey, setHtmlKey] = useState('')
  const [error, setError] = useState('')
  const [resourceWarning, setResourceWarning] = useState('')
  const [inspect, setInspect] = useState(true)
  const [notRendered, setNotRendered] = useState(false)
  const [reload, setReload] = useState(0)
  const [deviceId, setDeviceId] = useState('iphone14')
  const nonce = useRef('')

  const requestedWidth = Number(width)
  const isMobileViewport = requestedWidth <= 480
  const isTabletViewport = requestedWidth > 480 && requestedWidth <= 1024
  const viewportCategory = isMobileViewport ? 'mobile' : isTabletViewport ? 'tablet' : 'desktop'
  const selectedDevice = MOBILE_DEVICES.find(d => d.id === deviceId) || MOBILE_DEVICES[1]
  const effectiveWidth = isMobileViewport ? selectedDevice.width : requestedWidth
  const effectiveHeight = isMobileViewport ? selectedDevice.height : Math.max(600, 800 / Math.min(1, Math.max(0.05, availableWidth / requestedWidth)))

  const sourceKey = `${snapshot?.snapshotId}:${revision?.revisionId || 'design'}:${version}:${effectiveWidth}:${selectedPage}:${reload}`
  const scale = zoom === 'fit'
    ? isMobileViewport
      ? Math.min(1, Math.max(0.35, Math.min((availableWidth - 96) / effectiveWidth, (availableHeight - 132) / effectiveHeight)))
      : Math.min(1, Math.max(0.05, (availableWidth - 16) / effectiveWidth))
    : Number(zoom)
  const height = isMobileViewport ? effectiveHeight : Math.max(600, 800 / scale)

  useLayoutEffect(() => {
    const observer = new ResizeObserver(entries => {
      setAvailableWidth(entries[0].contentRect.width)
      setAvailableHeight(entries[0].contentRect.height)
    })
    if (host.current) observer.observe(host.current)
    return () => observer.disconnect()
  }, [])
  useEffect(() => {
    setHtml(''); setError(''); setResourceWarning(''); setNotRendered(false)
    if (!snapshot) return
    const controller = new AbortController()
    const url = new URL(`/api/snapshots/${snapshot.snapshotId}/preview?targetWidth=${effectiveWidth}&v=${version}`, window.location.origin)
    if (selectedPage) url.searchParams.set('nodeId', selectedPage)
    const requestNonce = crypto.randomUUID()
    nonce.current = requestNonce
    const source = revision ? import('../../lib/revisionPreview.js').then(({ revisionPreview }) => revisionPreview(snapshot.snapshotId, revision, controller.signal)) : fetch(url, { signal: controller.signal }).then(async response => {
      if (!response.ok) throw new Error(`Preview HTTP ${response.status}`)
      const missing = Number(response.headers.get('X-Layoutly-Missing-Assets') || 0)
      if (missing && !controller.signal.aborted) setResourceWarning(`Thiết kế còn thiếu ${missing} tài nguyên ảnh. Mở Import Figma và nhập lại cùng URL/token để tải bổ sung.`)
      return response.text()
    })
    source.then(text => {
      if (!controller.signal.aborted) { setHtml(preparePreview(text, url.href, requestNonce)); setHtmlKey(sourceKey) }
    }).catch(caught => {
      if (controller.signal.aborted) return
      setError(caught.message)
      onPreviewState?.(`${snapshot.snapshotId}:${version}`, 'error')
    })
    return () => controller.abort()
  }, [snapshot, effectiveWidth, version, revision, reload, selectedPage])
  useEffect(() => {
    const receive = event => {
      if (event.source !== frame.current?.contentWindow || event.data?.nonce !== nonce.current) return
      if (event.data.type === 'layoutly-select' && nodeByAnchor.has(event.data.id)) onSelect(nodeByAnchor.get(event.data.id).id)
      if (event.data.type === 'layoutly-highlight-result') setNotRendered(event.data.id === null)
      if (event.data.type === 'layoutly-preview-error') setError(`Preview runtime: ${event.data.id}`)
    }
    window.addEventListener('message', receive)
    return () => window.removeEventListener('message', receive)
  }, [nodeByAnchor, onSelect])
  function syncFrame() {
    frame.current?.contentWindow?.postMessage({ type: 'layoutly-mode', nonce: nonce.current, inspect }, '*')
    if (selected) frame.current?.contentWindow?.postMessage({ type: 'layoutly-highlight', nonce: nonce.current, id: nodeAnchor(selected) }, '*')
  }
  useEffect(syncFrame, [selected, inspect, html])

  function selectDevicePreset(id) {
    setDeviceId(id)
    const preset = MOBILE_DEVICES.find(d => d.id === id)
    if (preset) setWidth?.(preset.width)
  }

  const iframeNode = <iframe ref={frame} title="Snapshot preview" sandbox="allow-scripts" srcDoc={html} onLoad={() => { syncFrame(); onPreviewState?.(`${snapshot?.snapshotId}:${version}`, 'ready') }} style={{ width: effectiveWidth, height, transform: `scale(${scale})` }} />

  return <section className="we-canvas" ref={host} aria-label="Live Preview">
    <div className="we-canvas-tools">
      <div className="we-segment">
        <button className={`we-icon ${inspect ? 'is-active' : ''}`} type="button" title="Chọn node" aria-label="Chọn node" onClick={() => setInspect(true)}><MousePointer2 size={15} /></button>
        <button className={`we-icon ${!inspect ? 'is-active' : ''}`} type="button" title="Tương tác với preview" aria-label="Tương tác với preview" onClick={() => setInspect(false)}><Play size={15} /></button>
      </div>
      <div className="we-device-switcher" role="group" aria-label="Chế độ xem thiết bị">
        <button type="button" className={viewportCategory === 'desktop' ? 'is-active' : ''} onClick={() => setWidth?.(1440)}><Monitor size={14} /><span>Desktop</span></button>
        <button type="button" className={viewportCategory === 'tablet' ? 'is-active' : ''} onClick={() => setWidth?.(768)}><Tablet size={14} /><span>Tablet</span></button>
        <button type="button" className={viewportCategory === 'mobile' ? 'is-active' : ''} onClick={() => setWidth?.(selectedDevice.width)}><Smartphone size={14} /><span>Mobile</span></button>
      </div>
      {isMobileViewport && <select className="we-device-preset" aria-label="Chọn kích thước điện thoại" value={deviceId} onChange={e => selectDevicePreset(e.target.value)}>
        {MOBILE_DEVICES.map(d => <option key={d.id} value={d.id}>{d.label} ({d.width}×{d.height})</option>)}
      </select>}
      <span className="we-preview-source" title={revision?.revisionId}>{revision ? `${revision.status} · ${revision.revisionId}` : platform === 'MOBILE_APP' ? 'Mobile App Preview' : isMobileViewport ? 'Mobile Web Preview' : 'Live preview'}</span>
      <select className="we-canvas-zoom" aria-label="Zoom preview" value={zoom} onChange={e => setZoom?.(e.target.value)}><option value="fit">Fit · {Math.round(scale * 100)}%</option><option value="0.5">50%</option><option value="0.75">75%</option><option value="1">100%</option></select>
      <button className="we-icon" title="Reload preview" aria-label="Reload preview" disabled={!snapshot} onClick={() => setReload(v => v + 1)}><RefreshCw size={14} /></button>
      {snapshot && <button className="we-icon" type="button" title="Preview toàn màn hình" aria-label="Preview toàn màn hình" disabled={!html || htmlKey !== sourceKey} onClick={() => { const blob = html && htmlKey === sourceKey ? URL.createObjectURL(new Blob(['<!doctype html><html><body style="margin:0"><iframe sandbox="allow-scripts" style="border:0;width:100vw;height:100vh" srcdoc="' + html.replace(/&/g, '&amp;').replace(/"/g, '&quot;') + '"></iframe></body></html>'], { type: 'text/html' })) : null; window.open(blob || `/preview/${snapshot.snapshotId}`, '_blank', 'noopener,noreferrer'); if (blob) setTimeout(() => URL.revokeObjectURL(blob), 60000) }}><ExternalLink size={15} /></button>}
    </div>
    <label className="we-mobile-viewport">Viewport<select aria-label="Mobile canvas viewport" value={width} onChange={e => setWidth?.(Number(e.target.value))}><option value={1440}>Desktop · 1440</option><option value={1280}>Laptop · 1280</option><option value={768}>Tablet · 768</option><option value={430}>Mobile · 430</option><option value={390}>Mobile · 390</option></select></label>
    {notRendered && <p className="we-canvas-notice">Node nằm ngoài root preview hiện tại. Thuộc tính vẫn xem được.</p>}
    {resourceWarning && <p className="we-canvas-notice" role="status">{resourceWarning}</p>}
    <div className={`we-canvas-scroll ${isMobileViewport ? 'is-mobile-stage' : ''}`}>{snapshot ? error ? <p className="we-error" role="alert">{error}</p> : html && htmlKey === sourceKey
      ? isMobileViewport
        ? <div className="we-phone-frame" data-platform={platform}>
            <div className="we-phone-btn-mute" aria-hidden="true" />
            <div className="we-phone-btn-vol-up" aria-hidden="true" />
            <div className="we-phone-btn-vol-down" aria-hidden="true" />
            <div className="we-phone-btn-power" aria-hidden="true" />
            <div className="we-phone-bezel">
              <div className="we-phone-screen" style={{ width: effectiveWidth * scale, height: height * scale }}>
                <div className="we-phone-island" aria-hidden="true"><span className="we-phone-speaker" /><span className="we-phone-camera" /></div>
                {iframeNode}
                <div className="we-phone-home" aria-hidden="true" />
              </div>
            </div>
          </div>
        : <div className="we-preview-frame" style={{ width: effectiveWidth * scale, height: height * scale }}>{iframeNode}</div>
      : <p className="we-panel-empty">Đang tải preview...</p> : <div className="we-canvas-empty"><MousePointer2 size={28} /><h2>Thiết kế của bạn ở đây</h2><p>Chưa có snapshot được nhập.</p>{emptyAction}</div>}</div>
  </section>
}
