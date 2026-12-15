import { useEffect, useRef, useState } from 'react'
import { AlertTriangle, KeyRound, Loader2 } from 'lucide-react'
import { useAccount } from '../contexts/AccountContext.jsx'
import Brand from './public/Brand.jsx'
import '../styles/gate.css'

// Chỉ hiện sau một nhịp nhỏ: kiểm tra phiên thường xong trong vài trăm ms nên không cần chớp chữ.
function CheckingSession({ delay = 250 }) {
  const [visible, setVisible] = useState(false)
  useEffect(() => {
    const timer = setTimeout(() => setVisible(true), delay)
    return () => clearTimeout(timer)
  }, [delay])
  return <main className="public-app ly-gate" aria-busy="true">
    <div role="status" className={'ly-gate-checking' + (visible ? ' is-visible' : '')}>
      <span className="ly-spinner" aria-hidden="true" />
      <span>Đang kiểm tra phiên đăng nhập…</span>
    </div>
  </main>
}

function GateCard({ tone, icon: Icon, title, children, actions, role }) {
  return <main className="public-app ly-gate">
    <div className="ly-gate-inner">
      <Brand />
      <section className={'ly-gate-card' + (tone ? ' is-' + tone : '')} role={role}>
        <span className="ly-gate-icon" aria-hidden="true"><Icon size={22} strokeWidth={2} /></span>
        <h1>{title}</h1>
        <p>{children}</p>
        <div className="ly-gate-actions">{actions}</div>
      </section>
    </div>
  </main>
}

export default function RequireAccount({ children }) {
  const { user, loading, error, refresh } = useAccount()
  const [retrying, setRetrying] = useState(false)
  const lastError = useRef('')
  if (error) lastError.current = error

  async function retry() {
    setRetrying(true)
    try { await refresh() } finally { setRetrying(false) }
  }

  // Giữ nguyên thẻ lỗi trong lúc thử lại để màn hình không chớp trắng.
  if (!user && (error || retrying)) {
    return <GateCard
      tone="danger"
      icon={AlertTriangle}
      role="alert"
      title="Không kiểm tra được phiên đăng nhập"
      actions={<button type="button" className="ly-button ly-button-primary" disabled={retrying} onClick={retry}>
        {retrying ? <><Loader2 size={16} className="ly-gate-spin" aria-hidden="true" />Đang thử lại…</> : 'Thử lại'}
      </button>}
    >{error || lastError.current}</GateCard>
  }
  if (loading && !user) return <CheckingSession />
  if (!user) {
    return <GateCard
      icon={KeyRound}
      title="Đăng nhập để mở dự án"
      actions={<>
        <a className="ly-button ly-button-primary" href="/#/login">Đăng nhập</a>
        <a className="ly-button ly-button-quiet" href="/#/register">Tạo tài khoản</a>
      </>}
    >Lưu và mở lại thiết kế trong tài khoản Layoutly của bạn.</GateCard>
  }
  return children
}
