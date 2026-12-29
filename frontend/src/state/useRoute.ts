import { useEffect, useState } from 'react';
import { currentLocation, subscribeToLocation, type AppLocation } from './router';

/**
 * A URL é a única dona da rota: o estado local só espelha `window.location` e reage a
 * popstate/navegação interna. Nada de rota paralela em store ou contexto.
 */
export function useRoute(): AppLocation {
  const [location, setLocation] = useState<AppLocation>(() => currentLocation());

  useEffect(() => {
    const sync = () => setLocation(currentLocation());
    const unsubscribe = subscribeToLocation(sync);
    // Alinha caso a URL tenha mudado entre o primeiro render e a assinatura dos eventos.
    sync();
    return unsubscribe;
  }, []);

  return location;
}
