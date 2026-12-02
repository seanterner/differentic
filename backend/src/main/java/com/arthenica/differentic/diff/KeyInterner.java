package com.arthenica.differentic.diff;

import java.util.HashMap;
import java.util.Map;

/** Interns comparison keys to integers for one section pair. */
final class KeyInterner {

    private final Map<String, Integer> ids = new HashMap<>();

    int intern(String key) {
        Integer id = ids.get(key);
        if (id == null) {
            id = ids.size();
            ids.put(key, id);
        }
        return id;
    }
}
