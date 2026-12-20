import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AuthProvider } from './auth/AuthContext';
import { RequireAuth } from './components/RequireAuth';
import { Shell } from './components/Shell';
import { Activity } from './pages/Activity';
import { Notifications } from './pages/Notifications';
import { Approvals } from './pages/Approvals';
import { Audit } from './pages/Audit';
import { Configuration } from './pages/Configuration';
import { AddMoney } from './pages/AddMoney';
import { VerifyEmail } from './pages/VerifyEmail';
import { Funding } from './pages/Funding';
import { Payments } from './pages/Payments';
import { Reconciliation } from './pages/Reconciliation';
import { Users } from './pages/Users';
import { Login } from './pages/Login';
import { Overview } from './pages/Overview';
import { Register } from './pages/Register';
import { Security } from './pages/Security';
import { Send } from './pages/Send';

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route path="/register" element={<Register />} />
      <Route path="/verify-email" element={<VerifyEmail />} />
      <Route element={<RequireAuth />}>
        <Route element={<Shell />}>
          <Route index element={<Overview />} />
          <Route path="send" element={<Send />} />
          <Route path="add-money" element={<AddMoney />} />
          <Route path="activity" element={<Activity />} />
          <Route path="notifications" element={<Notifications />} />
          <Route path="ops/payments" element={<Payments />} />
          <Route path="ops/funding" element={<Funding />} />
          <Route path="ops/approvals" element={<Approvals />} />
          <Route path="ops/reconciliation" element={<Reconciliation />} />
          <Route path="admin/users" element={<Users />} />
          <Route path="admin/config" element={<Configuration />} />
          <Route path="admin/audit" element={<Audit />} />
          <Route path="security" element={<Security />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

export function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </BrowserRouter>
  );
}
