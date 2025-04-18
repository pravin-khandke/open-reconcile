import { Link, Navigate, Outlet } from 'react-router-dom';
import { useAuth } from '../auth';

/** Everything behind the login: redirects to /login without a session and shows the header. */
export function Layout() {
  const { user, loading, logout } = useAuth();
  if (loading) return <p className="notice">Loading...</p>;
  if (!user) return <Navigate to="/login" replace />;
  return (
    <>
      <header className="topbar">
        <Link to="/" className="brand">open-reconcile</Link>
        <span className="who">{user.username} ({user.role})</span>
        <button type="button" onClick={() => void logout()}>Sign out</button>
      </header>
      <Outlet />
    </>
  );
}
