package tg.configshop.telegram.containers;

import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Component;
import tg.configshop.constants.CallbackName;
import tg.configshop.telegram.callbacks.Callback;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static tg.configshop.constants.CallbackName.*;

@Component
public class CallbackContainer {
    private final ImmutableMap<String, Callback> callbacks;

    public CallbackContainer(List<Callback> callbackList) {
        HashMap<String, Callback> map = new HashMap<>();
        for (Callback callback : callbackList) {
            map.put(callback.getCallback().getCallbackName(), callback);
        }
        // Old messages still contain buttons for the device menu and the previous tariff selector.
        redirect(map, REFERRAL, REF_LIST, REF_ANALYTICS);
        redirect(map, SUBSCRIPTION, BUY_MENU, DEVICES, DELETE_DEVICES, BUY_MORE_DEVICES,
                CONFIRM_DEVICE_PURCHASE, PREVIEW_DEVICE_PURCHASE);
        redirect(map, BUY_SUB_MENU, BUY_PERIOD_30, BUY_PERIOD_90, BUY_PERIOD_180, BUY_PERIOD_360);
        callbacks = ImmutableMap.copyOf(map);
    }

    private static void redirect(Map<String, Callback> callbacks, CallbackName target, CallbackName... aliases) {
        var callback = callbacks.get(target.getCallbackName());
        if (callback == null) return;
        for (var alias : aliases) callbacks.put(alias.getCallbackName(), callback);
    }

    public Callback retrieveCallback(String callbackIdentifier) {
        return callbacks.get(callbackIdentifier);
    }
}
