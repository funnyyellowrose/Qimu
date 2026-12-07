package com.echocyan.qimu.interaction.likes;

import java.util.List;

/** Redis 日志项；所有长整型以十进制字符串送入 Lua。 */
public record LikeCommand(int bucket, String id, String previous, long generation, long user,
                          long article, long author, boolean desired, String request, int delta) {
    public record Position(long millis, long sequence) {
        static Position parse(String id) {
            String[] parts = id.split("-", -1);
            if (parts.length != 2) throw new IllegalArgumentException("Invalid stream ID");
            var position = new Position(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
            if(position.millis()<0 || position.sequence()<0) throw new IllegalArgumentException("Negative stream ID");
            return position;
        }
    }

    static LikeCommand decode(int bucket, String value) {
        String[] f = value.split("\\|", -1);
        if (f.length != 9) throw new IllegalArgumentException("Invalid like command");
        Position.parse(f[0]);
        Position.parse(f[1]);
        if (!List.of("0","1").contains(f[6])) throw new IllegalArgumentException("Invalid state");
        return new LikeCommand(bucket, f[0], f[1], Long.parseLong(f[2]), Long.parseLong(f[3]),
                Long.parseLong(f[4]), Long.parseLong(f[5]), f[6].equals("1"), f[7], Integer.parseInt(f[8]));
    }
}
