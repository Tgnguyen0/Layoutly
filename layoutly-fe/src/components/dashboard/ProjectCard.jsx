import { MoreHorizontal } from 'lucide-react'
import { useLayoutEffect, useRef, useState } from 'react'
import { snapshotDate } from '../../lib/workspace.js'

// Thẻ dự án đã lưu trong tài khoản (bảng projects ở DB).
export default function ProjectCard({ project, onRename, onDelete }) {
  const [menu, setMenu] = useState(false)
  const [scale, setScale] = useState(.17)
  const thumbnail = useRef(null)
  useLayoutEffect(() => {
    const observer = new ResizeObserver(entries => setScale(entries[0].contentRect.width / 1440))
    if (thumbnail.current) observer.observe(thumbnail.current)
    return () => observer.disconnect()
  }, [])
  const url = project.snapshotId ? `/?snapshotId=${encodeURIComponent(project.snapshotId)}` : '/#/workspace'
  const format = project.framework === 'HTML' ? 'HTML / CSS' : 'React'
  return <article className="db-card">
    <a ref={thumbnail} className="db-thumbnail" href={url} aria-label={`Mở ${project.name}`}>
      {project.snapshotId && <iframe title={`Thumbnail ${project.name}`} sandbox="allow-scripts" src={`/api/snapshots/${project.snapshotId}/preview?targetWidth=1440`} style={{ transform: `scale(${scale})` }} tabIndex={-1} loading="lazy" />}
    </a>
    <div className="db-card-content">
      <div>
        <a href={url}><h2>{project.name}</h2></a>
        <button type="button" className="we-icon" title="Menu dự án" aria-label="Menu dự án" aria-expanded={menu} onClick={() => setMenu(!menu)}><MoreHorizontal size={16} /></button>
      </div>
      <span className="db-format">{format}</span>
      <p>{snapshotDate(project.updatedAt)}</p>
      {menu && <div className="db-card-menu">
        <a href={url}>Mở dự án</a>
        {project.snapshotId && <a href={`/preview/${project.snapshotId}`} target="_blank" rel="noreferrer">Mở preview</a>}
        <a href={`/api/projects/${project.id}/download`}>Tải ZIP</a>
        <button type="button" onClick={() => { setMenu(false); onRename(project) }}>Đổi tên</button>
        <button type="button" onClick={() => { setMenu(false); onDelete(project) }}>Xóa</button>
      </div>}
    </div>
  </article>
}