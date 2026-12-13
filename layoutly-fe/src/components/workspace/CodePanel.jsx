import { useState } from 'react'
import { Check, ChevronDown, Copy, FileCode2, ShieldCheck, ShieldAlert, Sparkles } from 'lucide-react'
import WorkspaceFileExplorer from './WorkspaceFileExplorer.jsx'

const names = { HTML: 'index.html', CSS: 'styles.css', REACT: 'App.jsx', REACT_NATIVE: 'Screen.tsx', JSON: 'DesignNode.json' }
const labels = { HTML: 'HTML', CSS: 'CSS', REACT: 'React', REACT_NATIVE: 'React Native', JSON: 'JSON' }
const tokenPattern = /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`|\b(?:import|from|export|default|function|return|const|let|if|else|class|new|true|false|null|async|await|interface)\b|<\/?[\w.-]+|\b\d+(?:\.\d+)?\b)/g

export function HighlightedCode({ code }) {
  return <code>{code.split('\n').map((line, index) => <span className="we-source-line" key={index}><span className="we-line-number" aria-hidden="true">{index + 1}</span>{line.split(tokenPattern).map((part, i) => { const kind = /^['"`]/.test(part) ? 'string' : /^\/[/\*]/.test(part) ? 'comment' : /^<\/?\w/.test(part) ? 'tag' : /^\d/.test(part) ? 'number' : /^(import|from|export|default|function|return|const|let|if|else|class|new|true|false|null|async|await|interface)$/.test(part) ? 'keyword' : ''; return kind ? <span className={`we-token-${kind}`} key={i}>{part}</span> : part })}{'\n'}</span>)}</code>
}

export default function CodePanel({ workspace, onCollapse }) {
  const [copied, setCopied] = useState(false)
  const [copyError, setCopyError] = useState('')
  const files = (workspace.files || []).filter(file => /\.(jsx?|tsx?|css|html|json|md)$/.test(file))
  const selectedFile = workspace.selectedFile || (workspace.viewRevision ? files.find(file => workspace.tab === 'CSS' ? file.endsWith('.css') : workspace.tab === 'HTML' ? file.endsWith('.html') : workspace.tab === 'REACT' ? file === 'src/App.jsx' : false) : null)

  const isMobileApp = workspace.effectivePlatform === 'MOBILE_APP'
  const visibleTabs = isMobileApp
    ? ['REACT_NATIVE', 'JSON']
    : ['HTML', 'CSS', 'REACT', 'REACT_NATIVE', 'JSON']

  const opt = workspace.optResult
  const displayedCode = opt && opt.enabled && workspace.optViewMode === 'optimized'
    ? opt.optimizedCode
    : opt && workspace.optViewMode === 'initial'
      ? opt.initialCode
      : workspace.code

  async function copy() {
    try { await navigator.clipboard.writeText(displayedCode || ''); setCopied(true); setCopyError('') }
    catch { setCopyError('Không thể truy cập clipboard.') }
  }

  function toggleOpt() {
    const next = !workspace.optEnabled
    workspace.setOptEnabled?.(next)
    if (next) workspace.runOptimization?.(true, workspace.optLevel)
  }

  function selectLevel(level) {
    workspace.setOptLevel?.(level)
    if (workspace.optEnabled) workspace.runOptimization?.(true, level)
  }

  return <section className="we-code-panel" aria-label="Mã nguồn sinh ra">
    <div className="we-panel-tabs">
      {visibleTabs.map(tab => <button type="button" className={workspace.tab === tab ? 'is-active' : ''} key={tab} onClick={() => { workspace.setTab(tab); setCopied(false) }}>{labels[tab]}</button>)}
      {workspace.setPlatformMode && <select className="we-platform-select" aria-label="Nền tảng sinh mã" value={workspace.platformMode || 'AUTO'} onChange={e => { const val = e.target.value; workspace.setPlatformMode(val); if (val === 'MOBILE_APP') workspace.setTab('REACT_NATIVE'); else if (workspace.tab === 'REACT_NATIVE') workspace.setTab('REACT') }}>
        <option value="AUTO">Auto ({workspace.effectivePlatform || 'DESKTOP_WEB'})</option>
        <option value="DESKTOP_WEB">Desktop Web</option>
        <option value="MOBILE_WEB">Mobile Web</option>
        <option value="MOBILE_APP">Mobile App (RN)</option>
      </select>}
      <button className="we-icon" title="Thu gọn code" aria-label="Thu gọn code" onClick={onCollapse}><ChevronDown size={16} /></button>
    </div>

    {workspace.tab !== 'JSON' && workspace.runOptimization && <div className="we-opt-bar" aria-label="AI Code Optimization">
      <button type="button" className={`we-opt-toggle ${workspace.optEnabled ? 'is-on' : ''}`} onClick={toggleOpt} disabled={!workspace.snapshot || workspace.optBusy}>
        <Sparkles size={13} />
        <span>AI Optimization: {workspace.optEnabled ? 'ON' : 'OFF'}</span>
      </button>
      <div className="we-opt-levels" role="group" aria-label="Optimization Level">
        {['BASIC', 'STANDARD', 'ADVANCED'].map(lvl => <button type="button" key={lvl} className={workspace.optLevel === lvl ? 'is-active' : ''} onClick={() => selectLevel(lvl)} disabled={workspace.optBusy}>{lvl[0] + lvl.slice(1).toLowerCase()}</button>)}
      </div>
      {workspace.optEnabled && <button type="button" className="we-opt-run" onClick={() => workspace.runOptimization(true, workspace.optLevel)} disabled={!workspace.snapshot || workspace.optBusy}>{workspace.optBusy ? 'Đang tối ưu…' : 'Chạy tối ưu'}</button>}
      {opt && <div className="we-opt-compare">
        <button type="button" className={workspace.optViewMode === 'initial' ? 'is-active' : ''} onClick={() => workspace.setOptViewMode('initial')}>Initial</button>
        <button type="button" className={workspace.optViewMode === 'optimized' ? 'is-active' : ''} onClick={() => workspace.setOptViewMode('optimized')}>Optimized</button>
        <span className={`we-opt-badge ${opt.validationPassed && !opt.fallbackUsed ? 'is-ok' : 'is-warn'}`}>
          {opt.validationPassed && !opt.fallbackUsed ? <ShieldCheck size={13} /> : <ShieldAlert size={13} />}
          {opt.fallbackUsed ? 'Fallback an toàn' : opt.usedLlm ? `LLM (${opt.provider})` : 'Rule-based'}
        </span>
      </div>}
    </div>}

    {opt && opt.enabled && <div className="we-opt-summary">
      {opt.changes?.length > 0 && <span><strong>Thay đổi:</strong> {opt.changes.join(' · ')}</span>}
      {opt.renamedSymbols?.length > 0 && <span><strong>Chuẩn hóa tên:</strong> {opt.renamedSymbols.map(s => `${s.from}→${s.to}`).join(', ')}</span>}
      {opt.extractedComponents?.length > 0 && <span><strong>Component tách:</strong> {opt.extractedComponents.join(', ')}</span>}
      {opt.validationErrors?.length > 0 && <span className="we-error"><strong>Cảnh báo kiểm tra:</strong> {opt.validationErrors.join('; ')}</span>}
    </div>}

    {workspace.viewRevision && <div className="we-revision-switch"><span>{workspace.viewRevision.status} · {workspace.viewRevision.revisionId}</span>{workspace.viewRevision.status === 'DRAFT' && <><button onClick={() => workspace.setViewRevision(workspace.acceptedRevision || { revisionId: 'rev_000_baseline', targetFramework: workspace.viewRevision.targetFramework, status: 'BASELINE' })}>Before</button></>}{workspace.comparisonDraft && workspace.viewRevision.revisionId !== workspace.comparisonDraft.revisionId && <button onClick={() => workspace.setViewRevision(workspace.comparisonDraft)}>After</button>}</div>}
    <div className="we-code-body"><WorkspaceFileExplorer files={files} selected={selectedFile} hasSnapshot={Boolean(workspace.snapshot)} onSelect={file => { workspace.setSelectedFile(file); setCopied(false) }} />
    <div className="we-code-document"><div className="we-code-title"><span><FileCode2 size={13} />{workspace.tab === 'JSON' ? names.JSON : selectedFile || names[workspace.tab]}</span><small>{opt && opt.enabled ? `${workspace.optViewMode === 'initial' ? 'Initial' : 'Optimized'} · ${opt.level}` : 'Read only'}</small><button className="we-icon" type="button" title="Copy code" aria-label="Copy code" disabled={!displayedCode} onClick={copy}>{copied ? <Check size={14} /> : <Copy size={14} />}</button></div><pre><HighlightedCode code={displayedCode || (workspace.snapshot ? 'Đang tải mã nguồn…' : 'Chưa có mã nguồn.')} /></pre>{copyError && <p className="we-error" role="alert">{copyError}</p>}</div></div>
  </section>
}
