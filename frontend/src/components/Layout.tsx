import { Link, Navigate, NavLink, Outlet } from 'react-router-dom';
import { useAuth } from '../auth';

interface Item { to: string; label: string; end?: boolean }

const COMMON: Item[] = [
  { to: '/', label: 'Review', end: true },
  { to: '/imports', label: 'Imports' },
  { to: '/export', label: 'Export' },
  { to: '/audit', label: 'Audit' },
];
const ADMIN: Item[] = [
  { to: '/admin/settings', label: 'Settings' },
  { to: '/admin/users', label: 'Users' },
  { to: '/admin/profiles', label: 'Profiles' },
  { to: '/admin/plugins', label: 'Plugins' },
];

/** Everything behind the login: redirects to /login without a session and shows the header and menu. */
export function Layout() {
  const { user, loading, logout } = useAuth();
  if (loading) return <p className="notice">Loading...</p>;
  if (!user) return <Navigate to="/login" replace />;
  const items = user.role === 'ADMIN' ? [...COMMON, ...ADMIN] : COMMON;
  return (
    <>
      <header className="topbar">
        <Link to="/" className="brand">open-reconcile</Link>
        <nav aria-label="Main" className="mainnav">
          {items.map((i) => (
            <NavLink key={i.to} to={i.to} end={i.end}>{i.label}</NavLink>
          ))}
        </nav>
        <span className="who">{user.username} ({user.role})</span>
        <button type="button" onClick={() => void logout()}>Sign out</button>
      </header>
      <Outlet />
    </>
  );
}
