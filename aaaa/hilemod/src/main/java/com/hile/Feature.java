package com.hile;

import net.minecraft.client.option.KeyBinding;

public class Feature {
    public final String name;
    public final int defaultKey;
    public boolean on;
    public KeyBinding key;

    public Feature(String name, int defaultKey) {
        this.name = name;
        this.defaultKey = defaultKey;
    }

    public void toggle() {
        on = !on;
    }
}
