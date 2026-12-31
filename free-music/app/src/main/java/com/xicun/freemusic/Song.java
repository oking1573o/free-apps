package com.xicun.freemusic;

public class Song {
    public String title, artist, uri;
    public long duration, albumId;
    public boolean isSource;
    public String coverUrl = "";
    public Song(String t, String a, String u, long d, long album, boolean src) {
        title = t; artist = a; uri = u; duration = d; albumId = album; isSource = src;
    }
}
