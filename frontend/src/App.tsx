import { Route, Routes } from 'react-router-dom';
import { AuthProvider } from './auth';
import { Layout } from './components/Layout';
import { RequireAdmin } from './components/RequireAdmin';
import { Profiles } from './pages/admin/Profiles';
import { Settings } from './pages/admin/Settings';
import { Plugins } from './pages/admin/Plugins';
import { Users } from './pages/admin/Users';
import { Audit } from './pages/Audit';
import { Export } from './pages/Export';
import { Imports } from './pages/Imports';
import { Login } from './pages/Login';
import { ReviewDetail } from './pages/ReviewDetail';
import { ReviewQueue } from './pages/ReviewQueue';

export function App() {
  return (
    <AuthProvider>
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route element={<Layout />}>
          <Route path="/" element={<ReviewQueue />} />
          <Route path="/export" element={<Export />} />
          <Route path="/audit" element={<Audit />} />
          <Route path="/imports" element={<Imports />} />
          <Route path="/payments/:id" element={<ReviewDetail />} />
          <Route path="/admin" element={<RequireAdmin />}>
            <Route path="settings" element={<Settings />} />
            <Route path="profiles" element={<Profiles />} />
            <Route path="plugins" element={<Plugins />} />
            <Route path="users" element={<Users />} />
            <Route path="*" element={<p className="notice">Page not found.</p>} />
          </Route>
        </Route>
        <Route path="*" element={<Login />} />
      </Routes>
    </AuthProvider>
  );
}
