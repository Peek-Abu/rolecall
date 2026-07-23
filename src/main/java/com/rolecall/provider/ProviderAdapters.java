package com.rolecall.provider;

import com.rolecall.pool.Provider;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class ProviderAdapters {
  private final Map<Provider, ProviderAdapter> byProvider = new EnumMap<>(Provider.class);

  public ProviderAdapters(List<ProviderAdapter> adapters) {
    for (ProviderAdapter adapter : adapters) {
      byProvider.put(adapter.provider(), adapter);
    }
  }

  public ProviderAdapter forProvider(Provider provider) {
    ProviderAdapter adapter = byProvider.get(provider);
    if (adapter == null) throw new IllegalArgumentException("No adapter for " + provider);
    return adapter;
  }
}
