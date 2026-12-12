import { useEffect, useRef, useState } from 'react'
import { FilePlus2, Menu, Plus, Search, X } from 'lucide-react'
import DashboardSidebar from '../components/dashboard/DashboardSidebar.jsx'
import ProjectCard from '../components/dashboard/ProjectCard.jsx'
import { projectApi } from '../lib/api.js'
import '../styles/editor.css'

function ProjectDialog({ dialog, onClose, onRename, onDelete }) {
  const ref = useRef(null)
  const isRename = dialog.type === 'rename'
  const [name, setName] = useState(dialog.project.name)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  useEffect(() => {
    ref.current.showModal()
    return () => ref.current?.close()
  }, [])
  async function submit(event) {
    event.preventDefault()
    if (busy) return
    setBusy(true); setError('')
    try {
      if (isRename) {
        const clean = name.trim()
        if (!clean || clean.length > 120) throw new Error('Tên dự án cần từ 1 đến 120 ký tự.')
        if (clean !== dialog.project.name) await onRename(dialog.project, clean)
      } else {
        await onDelete(dialog.project)
      }
      onClose()
    } catch (caught) {
      setError(caught.message)
      setBusy(false)
    }
  }
  return <dialog className="we-dialog" ref={ref} aria-labelledby="project-dialog-title" onCancel={event => { event.preventDefault(); if (!busy) onClose() }}>
    <form onSubmit={submit}>
      <div className="we-dialog-heading"><h2 id="project-dialog-title">{isRename ? 'Đổi tên dự án' : 'Xóa dự án'}</h2><button type="button" className="we-icon" aria-label="Đóng" disabled={busy} onClick={onClose}><X size={18} /></button></div>
      {isRename
        ? <label className="we-field">Tên dự án<input value={name} onChange={e => setName(e.target.value)} maxLength={120} required autoFocus autoComplete="off" /></label>
        : <p>Xóa dự án <strong>{dialog.project.name}</strong> khỏi tài khoản? Hành động này không hoàn tác được.</p>}
      {error && <p className="we-error" role="alert">{error}</p>}
      <div className="we-dialog-actions"><button type="button" className="ly-button ly-button-quiet" disabled={busy} onClick={onClose}>Hủy</button><button type="submit" className="ly-button ly-button-primary" disabled={busy}>{busy ? 'Đang xử lý...' : isRename ? 'Lưu tên' : 'Xóa dự án'}</button></div>
    </form>
  </dialog>
}

export default function DashboardPage() {
  const [projects, setProjects] = useState([])
  const [loading, setLoading] = useState(true)
  const [loginRequired, setLoginRequired] = useState(false)
  const [error, setError] = useState('')
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState('ALL')
  const [sort, setSort] = useState('newest')
  const [drawer, setDrawer] = useState(false)
  const [dialog, setDialog] = useState(null)
  useEffect(() => {
    const controller = new AbortController()
    projectApi.list(controller.signal)
      .then(list => setProjects(Array.isArray(list) ? list : []))
      .catch(caught => {
        if (controller.signal.aborted) return
        if (caught.status === 401) setLoginRequired(true)
        else setError(caught.message)
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [])
  async function rename(project, name) {
    await projectApi.rename(project.id, name)
    setProjects(list => list.map(item => item.id === project.id ? { ...item, name } : item))
  }
  async function remove(project) {
    await projectApi.remove(project.id)
    setProjects(list => list.filter(item => item.id !== project.id))
    // Workspace tự lưu snapshot đang mở nếu chưa có dự án: bỏ snapshot vừa xóa khỏi phiên để nó không tự tạo lại.
    try { if (project.snapshotId && sessionStorage.getItem('layoutly_snapshot_id') === project.snapshotId) sessionStorage.removeItem('layoutly_snapshot_id') } catch { /* bỏ qua */ }
  }
  useEffect(() => {
    if (!drawer) return
    const previous = document.activeElement
    const panel = document.querySelector('.db-sidebar')
    const focusable = () => [...panel.querySelectorAll('a[href],button:not(:disabled)')].filter(element => element.getClientRects().length)
    focusable()[0]?.focus()
    const close = event => {
      if (event.key === 'Escape') setDrawer(false)
      if (event.key === 'Tab') {
        const items = focusable()
        const first = items[0], last = items.at(-1)
        if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus() }
        if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus() }
      }
    }
    document.addEventListener('keydown', close)
    return () => { document.removeEventListener('keydown', close); previous?.focus?.() }
  }, [drawer])
  const counts = { ALL: projects.length, REACT: projects.filter(p => p.framework === 'REACT').length, HTML: projects.filter(p => p.framework === 'HTML').length }
  const needle = query.trim().toLowerCase()
  const visible = projects
    .filter(p => filter === 'SHARED' ? false : (filter === 'ALL' || p.framework === filter) && p.name.toLowerCase().includes(needle))
    .sort((a, b) => sort === 'name' ? a.name.localeCompare(b.name, 'vi') : (sort === 'oldest' ? 1 : -1) * (new Date(a.updatedAt) - new Date(b.updatedAt)))
  const hasProjects = projects.length > 0
  return <main id="public-main" className={`dashboard-page ${drawer ? 'db-drawer-open' : ''}`}>
    {drawer && <button className="db-backdrop" type="button" aria-label="Đóng sidebar" onClick={() => setDrawer(false)} />}
    <DashboardSidebar onClose={() => setDrawer(false)} />
    <section className="db-main"><div className="db-heading"><div><button type="button" className="we-icon db-menu" aria-label="Mở sidebar" onClick={() => setDrawer(true)}><Menu size={20} /></button><h1>Dự án của tôi</h1><p>Quản lý và tiếp tục với thiết kế đã nhập.</p></div><label className="db-search"><Search size={16} /><input placeholder="Tìm dự án, thư mục..." aria-label="Tìm dự án" value={query} onChange={e => setQuery(e.target.value)} /></label><a className="ly-button ly-button-primary" href="/#/workspace?import=1"><Plus size={17} />Tạo dự án mới</a></div>
      <div className="db-filters"><div className="we-segment">{[['ALL', `Tất cả (${counts.ALL})`], ['REACT', `React (${counts.REACT})`], ['HTML', `HTML/CSS (${counts.HTML})`], ['SHARED', 'Đã chia sẻ (0)']].map(([value, label]) => <button type="button" key={value} className={filter === value ? 'is-active' : ''} onClick={() => setFilter(value)}>{label}</button>)}</div><select aria-label="Sắp xếp dự án" value={sort} onChange={e => setSort(e.target.value)}><option value="newest">Mới nhất</option><option value="oldest">Cũ nhất</option><option value="name">Tên A–Z</option></select></div>
      {loginRequired && <p className="db-local-notice">Bạn cần <a href="/#/login">đăng nhập</a> để xem các dự án đã lưu trong tài khoản.</p>}
      {error && <p className="we-error" role="alert">{error}</p>}
      {loading ? <p className="we-panel-empty">Đang tải dự án...</p> : visible.length ? <div className="db-grid">{visible.map(project => <ProjectCard key={project.id} project={project} onRename={target => setDialog({ type: 'rename', project: target })} onDelete={target => setDialog({ type: 'delete', project: target })} />)}<a className="db-new-card" href="/#/workspace?import=1"><Plus size={26} /><strong>Tạo dự án mới</strong><span>Nhập Figma URL hoặc dùng Bridge từ plugin</span></a></div> : <div className="db-empty"><FilePlus2 size={42} /><h2>{hasProjects ? 'Không tìm thấy dự án' : 'Bắt đầu với thiết kế đầu tiên'}</h2><p>{hasProjects ? 'Thử một từ khóa hoặc bộ lọc khác.' : loginRequired ? 'Đăng nhập để xem dự án của bạn.' : 'Bạn chưa có dự án nào được lưu.'}</p><a className="ly-button ly-button-primary" href="/#/workspace?import=1"><Plus size={16} />Import Figma</a></div>}
    </section>
    {dialog && <ProjectDialog key={`${dialog.type}-${dialog.project.id}`} dialog={dialog} onClose={() => setDialog(null)} onRename={rename} onDelete={remove} />}
  </main>
}