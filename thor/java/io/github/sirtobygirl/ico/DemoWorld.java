package io.github.sirtobygirl.ico;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * The small game for the wait while the disc is read in: lead her by the hand to the door, and drive off the shadows that want to
 * take her. Seen from above, on a floor of 1240 x 1080 units. No part of ICO is in it. Plain Java, so that it runs in a test.
 */
final class DemoWorld {
    static final float W = 1240, H = 1080, WALL = 60;
    private static final float WALK = 215, HER_WALK = 190, HAND = 78, NEAR = 250, REACH = 150, CARRY = 95, GRAB = 34;

    static final class Shadow {
        float x, y, struck, age;
        int life = 2;
        boolean carries;
    }

    record Pillar(float x, float y, float radius) {}

    float x, y, faceX = 1, faceY, herX, herY;
    /** Where the finger is; the boy goes there. */
    float goalX, goalY;
    boolean going, hand, taken, over;
    float swing, doorX, doorY, poolX, poolY, sinking, light;
    int room, score, best;
    final List<Shadow> shadows = new ArrayList<>();
    final List<Pillar> pillars = new ArrayList<>();
    private final Random random;
    private float next;
    private int toCome;

    DemoWorld(long seed) {
        random = new Random(seed);
        begin();
    }

    void begin() {
        room = score = 0;
        over = false;
        enter();
        light = 0;
    }

    private void enter() {
        room++;
        boolean right = room % 2 == 1; // out on the side across
        x = right ? WALL + 90 : W - WALL - 90;
        y = 300 + random.nextInt(480);
        herX = x + (right ? -50 : 50);
        herY = y + 60;
        faceX = right ? 1 : -1;
        faceY = 0;
        doorX = right ? W - WALL : WALL;
        doorY = 250 + random.nextInt(580);
        going = taken = false;
        swing = sinking = 0;
        light = 1;
        shadows.clear();
        pillars.clear();
        poolX = W / 2 + random.nextInt(300) - 150;
        poolY = random.nextBoolean() ? 230 : H - 230;
        for (int i = 0; i < Math.min(5, 1 + room); i++) {
            float px = 330 + random.nextInt(580), py = 190 + random.nextInt(700);
            boolean free = Math.hypot(px - poolX, py - poolY) > 210; // and room to pass between two
            for (Pillar p : pillars) free &= Math.hypot(px - p.x, py - p.y) > 230;
            if (free) pillars.add(new Pillar(px, py, 34 + random.nextInt(22)));
        }
        toCome = Math.min(12, room + room / 3);
        next = room == 1 ? 2.5f : 1;
    }

    /** A tap: at a shadow close by he strikes; true when he did. */
    boolean strike(float atX, float atY) {
        if (over || swing > 0) return false;
        for (Shadow s : shadows) {
            if (Math.hypot(s.x - atX, s.y - atY) > 110 || Math.hypot(s.x - x, s.y - y) > REACH) continue;
            hit();
            return true;
        }
        return false;
    }

    private void hit() {
        swing = .32f;
        for (Iterator<Shadow> i = shadows.iterator(); i.hasNext(); ) {
            Shadow s = i.next();
            double away = Math.hypot(s.x - x, s.y - y);
            if (away > REACH) continue;
            faceX = (float) ((s.x - x) / Math.max(1, away));
            faceY = (float) ((s.y - y) / Math.max(1, away));
            s.struck = .7f;
            s.x += faceX * 60;
            s.y += faceY * 60;
            if (s.carries) {
                s.carries = taken = false;
                sinking = 0;
            }
            if (--s.life <= 0) {
                i.remove();
                score += 10;
            }
        }
    }

    void step(float dt) {
        if (over) return;
        dt = Math.min(dt, .05f);
        light = Math.max(0, light - dt * 1.5f);
        swing = Math.max(0, swing - dt);
        if (going && swing < .15f) {
            float[] at = walk(x, y, goalX, goalY, WALK * (hand ? .92f : 1) * dt);
            if (Math.hypot(goalX - x, goalY - y) > 8) {
                double way = Math.max(.001, Math.hypot(goalX - x, goalY - y));
                faceX = (float) ((goalX - x) / way);
                faceY = (float) ((goalY - y) / way);
            }
            x = at[0];
            y = at[1];
        }
        double apart = Math.hypot(herX - x, herY - y);
        hand = !taken && apart < HAND + 25;
        if (!taken && apart > HAND && apart < NEAR) {
            float[] at = walk(herX, herY, x, y, HER_WALK * dt);
            herX = at[0];
            herY = at[1];
        }
        come(dt);
        for (Shadow s : shadows) creep(s, dt);
        if (!taken && Math.hypot(x - doorX, y - doorY) < 95 && Math.hypot(herX - doorX, herY - doorY) < 190) {
            score += 50 + 10 * room;
            enter();
        }
        best = Math.max(best, score);
    }

    private void come(float dt) {
        if (toCome == 0 || (next -= dt) > 0) return;
        toCome--;
        next = Math.max(.7f, 4 - room * .35f);
        Shadow s = new Shadow();
        if (room > 5) s.life = 3;
        s.x = poolX;
        s.y = poolY;
        shadows.add(s);
    }

    private void creep(Shadow s, float dt) {
        s.age += dt;
        s.struck = Math.max(0, s.struck - dt);
        if (s.struck > 0 || s.age < .8f) return;
        float speed = Math.min(225, 110 + room * 11);
        if (s.carries) {
            float[] at = walk(s.x, s.y, poolX, poolY, CARRY * dt);
            herX = s.x = at[0];
            herY = s.y = at[1];
            if (Math.hypot(s.x - poolX, s.y - poolY) > 12) return;
            sinking += dt;
            if (sinking > 3) over = true;
            return;
        }
        // One takes her, the others get in his way.
        float[] at = taken ? walk(s.x, s.y, x, y, speed * .6f * dt) : walk(s.x, s.y, herX, herY, speed * dt);
        double off = Math.hypot(at[0] - x, at[1] - y);
        if (off < 44) { // round him
            float outX = (float) ((at[0] - x) / Math.max(1, off)), outY = (float) ((at[1] - y) / Math.max(1, off));
            at[0] = x + outX * 44 - outY * speed * dt;
            at[1] = y + outY * 44 + outX * speed * dt;
        }
        s.x = at[0];
        s.y = at[1];
        if (!taken && Math.hypot(s.x - herX, s.y - herY) < GRAB) s.carries = taken = true;
    }

    /** Towards a place, round what stands in the way. */
    private float[] walk(float fromX, float fromY, float toX, float toY, float by) {
        double way = Math.hypot(toX - fromX, toY - fromY);
        float nowX = way <= by ? toX : (float) (fromX + (toX - fromX) / way * by), nowY = way <= by ? toY : (float) (fromY + (toY - fromY) / way * by);
        for (Pillar p : pillars) {
            double off = Math.hypot(nowX - p.x, nowY - p.y), keep = p.radius + 24;
            if (off >= keep || off < .01) continue;
            float outX = (float) ((nowX - p.x) / off), outY = (float) ((nowY - p.y) / off);
            float side = outX * (toY - fromY) - outY * (toX - fromX) >= 0 ? 1 : -1; // and along it, the shorter way round
            nowX = (float) (p.x + outX * keep - outY * side * by * .8f);
            nowY = (float) (p.y + outY * keep + outX * side * by * .8f);
        }
        return new float[] {Math.max(WALL + 20, Math.min(W - WALL - 20, nowX)), Math.max(WALL + 60, Math.min(H - WALL - 20, nowY))};
    }
}
