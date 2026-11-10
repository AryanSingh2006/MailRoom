package com.example.mailroom.ingest;

import com.example.mailroom.provider.Provider;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
class ProviderAdapters {
    private final Map<Provider, ProviderAdapter> byProvider  = new EnumMap<>(Provider.class);

    ProviderAdapters(List<ProviderAdapter> all){
        for( ProviderAdapter adapter: all){
            if(byProvider.put(adapter.provider(), adapter) != null){
                throw new IllegalStateException("Duplicate provider: " + adapter.provider());
            }
        }
        for(Provider provider : Provider.values()){
            if(!byProvider.containsKey(provider)){
                throw new IllegalStateException("No adapter for: " + provider);
            }
        }
    }

    //Returning the adapter for the provider that was asked for
    ProviderAdapter forProvider(Provider provider){
        return byProvider.get(provider);
    }
}
