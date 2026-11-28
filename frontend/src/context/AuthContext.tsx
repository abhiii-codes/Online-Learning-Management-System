import React, { createContext, useContext, useState, useEffect } from 'react';
import { User } from '../types';
import { api } from '../services/api';

interface AuthContextType {
  user: User | null;
  loading: boolean;
  devProfile: boolean;
  profile: string;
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
    } catch {
      setUser(null);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    refreshUser();
    refreshConfig();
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
    <AuthContext.Provider value={{ user, loading, devProfile, profile, login, register, logout, switchDemoUser, refreshUser }}>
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
