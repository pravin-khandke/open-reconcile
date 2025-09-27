import { Outlet } from 'react-router-dom';
import { useAuth } from '../auth';

/** Guards the admin routes. The children never mount for a reviewer, so no admin call is made. The server still decides. */
export function RequireAdmin() {
  const { user } = useAuth();
  if (user?.role !== 'ADMIN') {
    return (
      <main>
        <h1>Not authorized</h1>
        <p>This area is for administrators only.</p>
      </main>
    );
  }
  return <Outlet />;
}
