import React, { createContext, useContext, useState, useEffect } from 'react';
import { User } from '../types';
import { api, ApiError } from '../services/api';

interface AuthContextType {
  user: User | null;
  loading: boolean;
  devProfile: boolean;
  profile: string;
  serviceError: string | null;
  clearServiceError: () => void;
  login: (email: string, pass: string) => Promise<void>;
  register: (name: string, email: string, pass: string) => Promise<void>;
  logout: () => Promise<void>;
  switchDemoUser: (email: string) => Promise<void>;
  refreshUser: () => Promise<void>;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [devProfile, setDevProfile] = useState<boolean>(false);
  const [profile, setProfile] = useState<string>('production');
  const [serviceError, setServiceError] = useState<string | null>(null);

  const clearServiceError = () => setServiceError(null);

  const refreshConfig = async () => {
    try {
      const cfg = await api.getAuthConfig();
      setDevProfile(Boolean(cfg.devProfile));
      setProfile(cfg.profile || 'production');
    } catch {
      // Fail closed: keep demo mode disabled by default
      setDevProfile(false);
    }
  };

  const refreshUser = async () => {
    try {
      const u = await api.getCurrentUser();
      setUser(u);
      setServiceError(null);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setUser(null);
        setServiceError(null);
      } else if (err instanceof ApiError && err.status === 503) {
        // Do not log user out or loop to login on DB 503 outage; surface service error banner cleanly
        setServiceError(err.message);
      } else if (err instanceof ApiError && err.status >= 500) {
        setServiceError(err.message);
      } else {
        setServiceError('Unable to reach server. Please retry.');
      }
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    const handleUnavailable = (e: Event) => {
      const custom = e as CustomEvent<string>;
      setServiceError(custom.detail || 'Service temporarily unavailable (503).');
    };
    const handleAvailable = () => {
      setServiceError(null);
    };
    window.addEventListener('lms:service-unavailable', handleUnavailable);
    window.addEventListener('lms:service-available', handleAvailable);

    refreshUser();
    refreshConfig();

    return () => {
      window.removeEventListener('lms:service-unavailable', handleUnavailable);
      window.removeEventListener('lms:service-available', handleAvailable);
    };
  }, []);

  const login = async (email: string, pass: string) => {
    const u = await api.login(email, pass);
    setUser(u);
  };

  const register = async (name: string, email: string, pass: string) => {
    const u = await api.register(name, email, pass);
    setUser(u);
  };

  const logout = async () => {
    try {
      await api.logout();
    } catch (err) {
      console.warn('Server logout notice:', err);
    } finally {
      setUser(null);
    }
  };

  const switchDemoUser = async (email: string) => {
    if (!devProfile) {
      throw new Error('Demo accounts and role switching are disabled outside the development profile.');
    }
    const u = await api.demoLogin(email);
    setUser(u);
  };

  return (
    <AuthContext.Provider value={{ user, loading, devProfile, profile, serviceError, clearServiceError, login, register, logout, switchDemoUser, refreshUser }}>
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
