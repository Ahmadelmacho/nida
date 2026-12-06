import { useEffect, useState } from 'react';
import { FloatingAlertWindow } from './windows/FloatingAlertWindow';
import { MainWindow } from './windows/MainWindow';
import { TrayPopoverWindow } from './windows/TrayPopoverWindow';

const currentRoute = (): string => window.location.hash.slice(1);

export default function App() {
  const [route, setRoute] = useState(currentRoute);

  useEffect(() => {
    const sync = (): void => setRoute(currentRoute());
    window.addEventListener('hashchange', sync);
    return () => window.removeEventListener('hashchange', sync);
  }, []);

  if (route.startsWith('/tray')) {
    return <TrayPopoverWindow />;
  }
  if (route.startsWith('/alert')) {
    return <FloatingAlertWindow />;
  }
  return <MainWindow />;
}
