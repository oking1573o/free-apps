package com.xicun.freemusic;

import java.util.ArrayList;
import java.util.List;

public class MusicSource {
    public String name, url;
    public long updatedAt; // millis, 0 = never
    public List<Song> tracks = new ArrayList<>();
    public boolean updating = false;

    public MusicSource(String name, String url) {
        this.name = name;
        this.url = url;
    }
}
