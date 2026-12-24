import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import javax.swing.*;

/**
 * 카카오톡 RPG 봇 사냥(Hunting) 밸런스 시뮬레이터
 *
 * Source/Hunting.js 의 솔로 사냥 경로(_Start → _Fight)를 옮긴 것입니다.
 * 턴 순서, 쿨타임, 자원 소모, CC, 회복, 몬스터 스킬, 도주, 룬 드랍을 코드와 같은 순서로 판정합니다.
 * 수치는 Resource/Kmjbot/DB/*.txt (JSON)를 직접 읽습니다.
 *
 * 실행: java HuntSim.java [key=value ...]   (콘솔)
 *       java HuntSim.java                   (GUI, 인자 없이 실행)
 *       java HuntSim.java gui               (GUI)
 *   예) java HuntSim.java field=1 target=boss heal=3 healpct=50
 *
 * 옵션 (기본값)
 *   db=               DB 폴더 (기본: ../../Resource/Kmjbot/DB 를 찾음)
 *   chars=300         캐릭터 수
 *   test=300          체크포인트마다 승률 측정 전투 수 (풀 회복 상태에서 측정)
 *   fights=800        성장 전투 수
 *   check=50,100,200,400,800  승률 측정 시점 (전투 수, 쉼표 구분)
 *   start=1000        시작 룬 (무기 1000 구매 후 남은 룬이 잔액)
 *   quest=0           초반 퀘스트 보상 합계 (Q1~Q13 = 16000), 시작 시 일괄 지급 가정
 *   die=100           패배 시 룬 손실 (도주는 손실 없음)
 *   race=all          all, 종족 이름(에레인/메르디안/탄/바덴), 또는 1~4
 *   field=1           사냥터 (Field.txt index)
 *   target=mixed      mixed(1~mobcount마리), boss(필드 보스 1:1), glia(몬스터 3 1:1), 또는 몬스터 번호 1:1
 *   skill=            공격 스킬 슬롯 번호 (쉼표, 최대 5). 비우면 종족 시작 스킬
 *   heal=0            회복 스킬 슬롯 번호 (쉼표, 최대 3). 0이면 없음
 *   healpct=50        회복 스킬을 쓸 HP % 기준
 *   cure=0            정화 스킬 번호. 0이면 없음
 *   potion=0          약초 사용 (재고 3, 룬 100, HP potionpct% 이하에서 HP +500, 턴 소모)
 *   potionpct=30      포션 사용 HP % 기준
 *   rest=50           HP가 이 % 아래이면 숙박 (0이면 숙박 안 함)
 *   restsp=1          1이면 쓸 수 있는 공격 스킬이 없을 때도 숙박 (0이면 HP 기준만)
 *   lodge=50          숙박 비용 (룬). 숙박하면 HP/MP/SP 전부 회복
 *   arrows=-1         활 화살: -1이면 발당 1룬, N이면 보유 N발 (소진 시 활 해제)
 *   noskill=0         공격 스킬 미사용 (비교용)
 *   gear=0            0: 룬으로 장비 구매, 3: 풀 장비 상시 착용 (상한 확인용)
 *   early=0           초반 룬 배수 적용 전투 수 (early=200 mult=3 같이 사용)
 *   mult=1            초반 룬 배수
 *   rank=0            결투장 결장 랭킹 버프 (BattleBuff.txt rank, 0이면 없음)
 *   trace=0           앞 N전투의 전투 로그를 출력 (첫 종족, 첫 캐릭터)
 *   seed=20260102     난수 시드
 *
 * 주의: 용병, 소환수, 보스 소환 아이템, 장비 강화/제작, 몬스터 경험치와 퀘스트, 이벤트 드랍은 아직 없음.
 *       AP(행동력)는 전투 수로 대신함. 스탯은 docs/종족.md 공식으로 계산하고 장비 값은 HuntSim에 고정함.
 */
public class HuntSim {

    // ---------- 설정 (기본값) ----------
    static String DB_DIR = "";
    static int CHARS = 300, TEST_FIGHTS = 300, MAX_FIGHTS = 800;
    static int[] CHECK = {50, 100, 200, 400, 800};
    static long START_RUNE = 1000, QUEST_RUNE = 0;
    static int DIE_RUNE = 100;
    static boolean POTION = false, NO_SKILL = false;
    static int POTION_PCT = 30, HEAL_PCT = 50, REST_PCT = 50, LODGE_RUNE = 50;
    static int GEAR_FORCE = 0, EARLY_FIGHTS = 0, EARLY_MULT = 1;
    static int FIELD = 1, RANK = 0, TRACE = 0;
    static boolean REST_SP = true;          // 쓸 수 있는 공격 스킬이 없으면 숙박
    static String RACE_OPT = "all";         // all, 종족 이름, 또는 1~4
    static String TARGET = "mixed";
    static List<String> SKILL_OPT = null;   // null이면 종족 시작 스킬
    static List<String> HEAL_OPT = new ArrayList<>();
    static String CURE_OPT = "0";
    static int ARROWS = -1;                 // -1: 발당 1룬, N: 보유 N발
    static long SEED = 20260102L;

    static final int WEAPON_COST = 1000, BODY_COST = 3000, SHIELD_COST = 1500, ARROW_COST = 1;
    static final int POTION_COST = 100, POTION_STOCK = 3, LIMIT_ABSORB = 250;
    static final String POTION_ITEM = "1";  // 약초 (FunctionalityItem.txt)
    static final double[] IMP = {1.75, 1.4, 1.75, 2.0, 1.75, 2.0};              // str con dex agi int luk (docs/종족.md 10장)
    static final int MAX_TURN = 300;        // MaxHuntingTrunCount (Const.js:41)
    static final int MIN_ATT_SPD = 500;     // MinAttackSpeedCounter (Const.js:55)
    static final int ATT_SPD_RATE = 3;      // MaxAttackSpeedRate (Const.js:56)
    static final int SKILL_SPACE = 5, HEAL_SPACE = 3;   // Const.js:29-30
    static final int NOT_PROVO = -9999;
    static final double CRI_RATE = 1.2, CRI_MAX = 3, RATE_WEIGHT = 100, HEAL_RATE = 2, MOB_HEAL_PCT = 50;
    static final int WIN = 1, LOSE = 0, FLEE = 2;

    static Random R;
    static Db DB;

    // ---------- DB 데이터 ----------
    static class Skill {
        String idx, name, kind, subkind, type, weapon, range, needhp, needmp, needsp;
        int count, time;
        boolean crit;
        double effect;
        String cc;
    }

    static class CcDef {
        String name, effect;
        double hit, damage, slow;
        int cont;
    }

    static class Drop {
        String idx;
        int count;
        double rate;
    }

    static class MobDef {
        String idx, name;
        double att, magic, def, atkspd, acc, avoid, crit, hp, mp, sp, skillRate;
        int runeMin, runeMax;
        List<String> skills = new ArrayList<>();
        List<Drop> drops = new ArrayList<>();
    }

    static class FieldDef {
        String idx, name, boss;
        int mobcount;
        List<String> monsters = new ArrayList<>();
    }

    static class BuffRow {
        double obtain, prob, amount;
    }

    static class Potion {
        String name, kind;
        int amount;
    }

    static class Db {
        final Map<String, Skill> skills = new HashMap<>();
        final Map<String, CcDef> ccs = new HashMap<>();
        final Map<String, MobDef> mobs = new HashMap<>();
        final Map<String, FieldDef> fields = new HashMap<>();
        final Map<Integer, BuffRow> buffs = new HashMap<>();
        final Map<String, Potion> potions = new HashMap<>();
        final Map<String, String> sundries = new HashMap<>();
    }

    static class Race {
        String name, skill, wkind;
        double[] inc;
        int watt, wmagic, wdef, wacc, wcrit, watkspd;
        boolean isMagic;
        Race(String n, double[] inc, String skill, String wk, int att, int magic, int def, int acc, int crit, int atkspd, boolean magicBody) {
            name = n; this.inc = inc; this.skill = skill; wkind = wk;
            watt = att; wmagic = magic; wdef = def; wacc = acc; wcrit = crit; watkspd = atkspd; isMagic = magicBody;
        }
    }

    // ---------- 런타임 상태 ----------
    // CC 상태 (Hunting.js의 cc 객체). cont == 0 이면 없음
    static class Cc {
        String name = "";
        double damage, slow;
        String effect = "";
        int cont, provo = NOT_PROVO, deathcount;

        static Cc of(CcDef d) {
            Cc c = new Cc();
            c.name = d.name; c.damage = d.damage; c.effect = d.effect; c.cont = d.cont; c.deathcount = d.cont;
            if (d.effect.contains("slow")) c.slow = d.slow;
            return c;
        }
        void assign(Cc o) {
            name = o.name; damage = o.damage; effect = o.effect; cont = o.cont;
            provo = o.provo; slow = o.slow; deathcount = o.deathcount;
        }
    }

    static void resetCc(Cc c) {
        c.name = ""; c.damage = 0; c.effect = ""; c.cont = 0;
        c.provo = NOT_PROVO; c.slow = 0; c.deathcount = 0;
    }

    // 효과 플래그 (userEffect / mobEffect)
    static class Fx {
        boolean att, skl, pot, avd, dth;
        void clear() { att = false; skl = false; pot = false; avd = false; dth = false; }
        void parse(String effect) {
            for (String e : effect.split(";")) {
                switch (e.trim()) {
                    case "attack": att = true; break;
                    case "skill": skl = true; break;
                    case "potion": pot = true; break;
                    case "avoid": avd = true; break;
                    case "dth": dth = true; break;
                    default: break;
                }
            }
        }
    }

    static class Hero {
        final String name = "캐릭터";
        final Race race;
        final int[] base;
        int gear;
        boolean weaponOn = true;
        double hp, mp, sp, maxHp, maxMp, maxSp;
        double att, magic, def, acc, avoid, crit, spd;
        double rune;
        int potions, arrows, absorbs;
        final List<Skill> atk = new ArrayList<>();
        final List<Skill> heal = new ArrayList<>();
        Skill cure;

        Hero(Race r, int[] base, int gear, int potions) {
            race = r; this.base = base; this.gear = gear; this.potions = potions;
            arrows = ARROWS >= 0 ? ARROWS : 0;
            atk.addAll(attackSlots(r));
            heal.addAll(healSlots());
            cure = (CURE_OPT.equals("0") || !DB.skills.containsKey(CURE_OPT)) ? null : DB.skills.get(CURE_OPT);
            calc();
            restore();
        }

        // 능력치 계산 (docs/종족.md, 기존 시뮬레이터 모델). 현재 HP/MP/SP는 유지하고 최대치를 넘지 않게 자른다
        void calc() {
            int str = (int) Math.floor(base[0] * race.inc[0]), con = (int) Math.floor(base[1] * race.inc[1]);
            int dex = (int) Math.floor(base[2] * race.inc[2]), agi = (int) Math.floor(base[3] * race.inc[3]);
            int in = (int) Math.floor(base[4] * race.inc[4]), luk = (int) Math.floor(base[5] * race.inc[5]);
            int com = base[7], spr = base[8];
            boolean far = race.wkind.equals("fw");
            int w = weaponOn ? 1 : 0;
            att = (far ? (str + 2 * dex) : (2 * str + dex)) + w * race.watt;
            magic = (2 * in + (com + spr) / 2) + w * race.wmagic;
            def = (2 * con + str) / 2 + w * race.wdef;
            acc = (2 * dex + in) / 3 + w * race.wacc;
            avoid = (agi + dex) / 2;
            crit = luk + w * race.wcrit;
            spd = (2 * agi + dex) / 5 + w * race.watkspd;
            maxHp = 7 * con + 3 * str + 2 * dex + in;
            maxMp = 2 * in;
            maxSp = str + dex;
            if ((gear & 1) != 0) {
                if (race.isMagic) { magic += 4; def += 4; maxHp += 5; maxMp += 30; }
                else { def += 7; maxHp += 30; maxSp += 5; }
            }
            if ((gear & 2) != 0) {
                if (far) crit += 3;
                else { def += 5; maxHp += 50; }
            }
            hp = Math.min(hp, maxHp); mp = Math.min(mp, maxMp); sp = Math.min(sp, maxSp);
        }

        void restore() { hp = maxHp; mp = maxMp; sp = maxSp; }

        double stat(String k) {
            switch (k) {
                case "attack": return att;
                case "magic": return magic;
                case "defense": return def;
                case "accuracy": return acc;
                case "avoid": return avoid;
                case "critical": return crit;
                case "atkspeed": return spd;
                case "hp": return hp;
                case "mp": return mp;
                case "sp": return sp;
                default: return 0;
            }
        }
    }

    static class Mob {
        final MobDef def;
        double hp, mp, sp, counter;
        final Cc cc = new Cc();
        final Fx fx = new Fx();
        Mob(MobDef d) { def = d; hp = d.hp; mp = d.mp; sp = d.sp; }
    }

    static class Retired {
        MobDef def;
        double mp, sp;
    }

    // 스킬/몬스터 스킬 판정 결과 (Hunting.js의 tmpSkill, tmpHealing, tmpCCRecovery 역할)
    static class Act {
        Skill s;
        double amount, cHp, cMp, cSp;
        boolean crit, jude;
        Cc cc;
        int target = -1;
        List<Integer> targets = new ArrayList<>();
        List<Retired> revives = new ArrayList<>();
    }

    // ---------- 공식 (Hunting.js 6007행~, 4011행~, 6023행~) ----------
    static double attCalc(double a, double d) {
        if (a == 0 && d == 0) return 0;
        return Math.floor(a * (a - d) / (a + d));
    }
    static double skillCalc(double att, double sub, Skill s, double def) {
        double full = att + Math.floor(sub / 2.0);
        double d = s.kind.equals("magic") ? def / 2.0 : def;
        return Math.floor(attCalc(full, d) * s.effect);
    }
    static double criChance(double my, double enemy) {
        return (my - enemy) / (my + enemy / 2.0 + RATE_WEIGHT) * 100.0;
    }
    static double criMult(double my, double enemy) {
        double data = ((my - enemy) * CRI_MAX) / (my + enemy / 2.0 + RATE_WEIGHT);
        return data < 0 ? CRI_RATE : data + CRI_RATE;
    }
    // true면 명중. Hunting.js _JudgAvoid
    static boolean hitRoll(double acc, double avoid) {
        double pct = (avoid - acc) / (avoid + acc / 2.0 + RATE_WEIGHT) * 100.0;
        return R.nextDouble() * 100.0 > pct;
    }
    // DB 값이 숫자가 아니면 0 (예: FunctionalityItem amount "1;100")
    static double num(String v) {
        if (v == null) return 0;
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // 자원 비용 계산. "all"이면 남은 전부(HP는 1 남김). 불가능하면 NaN
    static double need(String v, double cur, boolean hpKind) {
        if (v.equals("all")) {
            if (hpKind) return cur > 1 ? cur - 1 : Double.NaN;
            return cur > 0 ? cur : Double.NaN;
        }
        return num(v);
    }
    static double[] costs(Skill s, double hp, double mp, double sp) {
        double h = need(s.needhp, hp, true), m = need(s.needmp, mp, false), p = need(s.needsp, sp, false);
        if (Double.isNaN(h) || Double.isNaN(m) || Double.isNaN(p)) return null;
        return new double[]{h, m, p};
    }

    static double baseStat(MobDef d, String k) {
        switch (k) {
            case "attack": return d.att;
            case "magic": return d.magic;
            case "defense": return d.def;
            case "accuracy": return d.acc;
            case "avoid": return d.avoid;
            case "critical": return d.crit;
            case "atkspeed": return d.atkspd;
            case "hp": return d.hp;
            case "mp": return d.mp;
            case "sp": return d.sp;
            default: return 0;
        }
    }
    // _getCurrVitality: hp/mp/sp는 현재값, 나머지는 능력치
    static double mobStat(Mob m, String k) {
        switch (k) {
            case "hp": return m.hp;
            case "mp": return m.mp;
            case "sp": return m.sp;
            default: return baseStat(m.def, k);
        }
    }

    // CC 명중 판정 (Hunting.js _JudgCC). 실패하면 null
    static Cc rollCc(String idx) {
        CcDef d = DB.ccs.get(idx);
        if (d == null) return null;
        if (R.nextDouble() * 100.0 <= d.hit * 100.0) return Cc.of(d);
        return null;
    }

    // ---------- 전투 (Hunting.js _Fight 솔로 경로) ----------
    static class Battle {
        final Hero u;
        final List<Mob> mobs;
        final BuffRow buff;
        final boolean trace;
        final List<Retired> retired = new ArrayList<>();
        final int[] cdAtt, cdHeal;
        final StringBuilder log = new StringBuilder();
        final Cc uCc = new Cc();
        final Fx uFx = new Fx();
        double attMax, uCounter, runeMult = 1;
        int totalCnt, itemDrops;
        boolean lastCrit;

        Battle(Hero u, List<Mob> mobs, BuffRow buff, boolean trace) {
            this.u = u; this.mobs = mobs; this.buff = buff; this.trace = trace;
            cdAtt = new int[u.atk.size()];
            cdHeal = new int[u.heal.size()];
        }

        void say(String s) { if (trace) log.append(s).append('\n'); }

        int run() {
            // AttMaxSpd = 3 * max(500, 전원 공격속도)
            double max = MIN_ATT_SPD;
            max = Math.max(max, u.spd);
            for (Mob m : mobs) max = Math.max(max, m.def.atkspd);
            attMax = max * ATT_SPD_RATE;
            uCounter = attMax;
            for (Mob m : mobs) m.counter = attMax;

            long ticks = 0;
            while (true) {
                if (++ticks > 2000000) return FLEE;
                if (mobs.isEmpty()) return WIN;
                if (u.hp <= 0) {
                    say("  - 전투 가능한 유닛이 없어서 후퇴합니다.");
                    u.rune = Math.max(0, u.rune - DIE_RUNE);
                    say("  - 소지금 " + DIE_RUNE + " Rune을 잃습니다. 현재 Rune : " + (long) u.rune);
                    return LOSE;
                }
                if (totalCnt >= MAX_TURN) {
                    say("  - 몬스터들이 도망가기 시작합니다. (1회 사냥 턴수 " + MAX_TURN + ")");
                    return FLEE;
                }

                uCounter -= u.spd - Math.floor(u.spd * uCc.slow);
                if (uCounter <= 0) {
                    uCounter += attMax;
                    userTurn();
                    if (u.hp <= 0) continue;
                }
                for (int i = mobs.size() - 1; i >= 0; i--) {
                    if (u.hp <= 0) break;
                    Mob m = mobs.get(i);
                    m.counter -= m.def.atkspd - Math.floor(m.def.atkspd * m.cc.slow);
                    if (m.counter <= 0) {
                        m.counter += attMax;
                        totalCnt++;
                        mobTurn(i);
                    }
                }
            }
        }

        // ----- 플레이어 턴 -----
        void userTurn() {
            int sel = R.nextInt(mobs.size());
            totalCnt++;
            for (int i = 0; i < cdAtt.length; i++) if (cdAtt[i] > 0) cdAtt[i]--;
            for (int i = 0; i < cdHeal.length; i++) if (cdHeal[i] > 0) cdHeal[i]--;

            if (uCc.cont != 0) {
                if (uCc.damage != 0) {
                    double before = u.hp;
                    double dmg = Math.floor(u.maxHp * uCc.damage);
                    u.hp = Math.max(0, u.hp - dmg);
                    say("  - " + uCc.name + "의 효과로 " + (long) dmg + " 데미지 발생");
                    say("  - " + u.name + "의 Hp가 " + (long) before + " -> " + (long) u.hp + "로 줄어듬");
                    if (u.hp <= 0) {
                        say("  - " + u.name + "이(가) 정신을 잃었습니다");
                        return;
                    }
                }
                if (uCc.provo != NOT_PROVO && uCc.provo < mobs.size()) {
                    say("  - " + uCc.name + "의 효과로 " + mobs.get(uCc.provo).def.name + "을(를) 타겟팅합니다.");
                    sel = uCc.provo;
                }
                uFx.clear();
                if (!uCc.effect.isEmpty()) uFx.parse(uCc.effect);
                uCc.cont--;
                if (uFx.dth) {
                    uCc.deathcount--;
                    if (uCc.deathcount == 0) {
                        say("  - " + uCc.name + "의 효과로 " + u.name + "는 즉사 합니다.");
                        u.hp = 0;
                        return;
                    }
                    say("  - " + uCc.name + " 효과의 남은 카운터 : " + uCc.deathcount);
                }
            } else {
                resetCc(uCc);
                uFx.clear();
            }

            // 회복 > 상태이상 회복 > 포션 > 기본 공격 (소환은 미구현)
            Act heal = uFx.skl ? null : judgeHeal();
            Act cure = null;
            if (!uFx.skl && heal == null) cure = judgeCure();
            if (heal != null) applyUserHeal(heal);
            else if (cure != null) applyUserCure(cure);
            else if (!uFx.pot && POTION && potionReady()) drinkPotion();
            else userAttack(sel);
        }

        Act judgeHeal() {
            int slot = -1;
            for (int i = 0; i < u.heal.size(); i++) {
                if (cdHeal[i] > 0) continue;
                Skill s = u.heal.get(i);
                if (!s.type.equals("heal")) continue;
                double pct = Math.floor(u.hp * 100.0 / u.maxHp);
                if (pct > HEAL_PCT) continue;
                slot = i;
                break;
            }
            if (slot < 0) return null;
            Skill s = u.heal.get(slot);
            double[] c = costs(s, u.hp, u.mp, u.sp);
            if (c == null || !weaponOk(s) || !(c[0] < u.hp && c[1] <= u.mp && c[2] <= u.sp)) return null;
            double amount = Math.floor((u.stat(s.kind) + u.stat(s.subkind) / 2.0) * HEAL_RATE * s.effect);
            if (amount <= 0) amount = 1;
            cdHeal[slot] = s.time;
            Act a = new Act();
            a.s = s; a.amount = amount; a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            return a;
        }

        Act judgeCure() {
            if (u.cure == null || uCc.name.isEmpty()) return null;
            Skill s = u.cure;
            double[] c = costs(s, u.hp, u.mp, u.sp);
            if (c == null || !weaponOk(s) || !(c[0] < u.hp && c[1] <= u.mp && c[2] <= u.sp)) return null;
            Act a = new Act();
            a.s = s; a.jude = true; a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            return a;
        }

        void applyUserHeal(Act a) {
            u.hp -= a.cHp; u.mp -= a.cMp; u.sp -= a.cSp;
            say("  - [" + a.s.name + "] 스킬을 시전");
            u.hp = Math.min(u.maxHp, u.hp + a.amount);
            say("  - 자신에게 " + (long) a.amount + "을(를) 회복");
        }

        void applyUserCure(Act a) {
            u.hp -= a.cHp; u.mp -= a.cMp; u.sp -= a.cSp;
            say("  - [" + a.s.name + "] 스킬을 시전");
            say("  - 자신의 CC 제거");
            resetCc(uCc);
            uFx.clear();
        }

        boolean potionReady() {
            return u.potions > 0 && DB.potions.containsKey(POTION_ITEM)
                && Math.floor(u.hp * 100.0 / u.maxHp) <= POTION_PCT;
        }

        void drinkPotion() {
            Potion p = DB.potions.get(POTION_ITEM);
            u.potions--;
            say("  - " + p.name + "을(를) 사용");
            double add = p.kind.equals("recovery") ? u.maxHp * p.amount / 100.0 : p.amount;
            u.hp = Math.min(u.maxHp, u.hp + add);
            say("  - +" + (long) add + "을(를) 회복");
        }

        boolean weaponOk(Skill s) { return u.weaponOn && s.weapon.equals(u.race.wkind); }

        // 활 화살 1개 소모 (Hunting.js:1049-1053). 화살이 없으면 활을 내려놓고 능력치 재계산
        void consumeArrow() {
            if (!u.race.wkind.equals("fw") || !u.weaponOn) return;
            boolean ok;
            if (ARROWS < 0) {
                ok = u.rune >= ARROW_COST;
                if (ok) u.rune -= ARROW_COST;
            } else {
                ok = u.arrows > 0;
                if (ok) u.arrows--;
            }
            if (!ok) {
                say("  - (주의)화살을 다 소모하여 활을 내려놓습니다.");
                u.weaponOn = false;
                u.calc();
            }
        }

        void userAttack(int sel) {
            if (uFx.att) {
                say("  - " + uCc.name + "의 효과로 공격이 불가합니다.");
                return;
            }
            Act sk = uFx.skl ? null : pickSkill(sel);
            int start = sel, len = sel + 1;
            if (sk != null) {
                u.hp -= sk.cHp; u.mp -= sk.cMp; u.sp -= sk.cSp;
                say("  - [" + sk.s.name + "] 스킬을 시전");
                if (!sk.s.range.equals("single")) {
                    say("  - [" + sk.s.name + "] 전체 스킬 판정!");
                    int n = mobs.size(), c = sk.s.count;
                    if (c >= n) { start = 0; len = n; }
                    else {
                        int r = c - (sel + 1);
                        if (r >= 0) { start = 0; len = c; }
                        else { start = -r; len = c - r; }
                    }
                }
            }
            for (int j = start; j < len; j++) {
                Mob t = mobs.get(j);
                double dmg;
                if (sk != null) {
                    if (sk.s.range.equals("single")) {
                        dmg = sk.amount;
                    } else {
                        dmg = skillCalc(u.stat(sk.s.kind), u.stat(sk.s.subkind), sk.s, t.def.def);
                        if (sk.crit) dmg = Math.floor(dmg * criMult(u.crit, t.def.crit));
                        if (dmg <= 0) dmg = 1;
                    }
                } else {
                    consumeArrow();
                    dmg = attack(u.att, u.crit, t.def.crit, t.def.def);
                    if (lastCrit) say("  - (크리티컬!!)");
                }
                say("  - " + t.def.name + "을(를) 공격 " + (long) dmg + "데미지");
                if (buff != null) dmg = Math.floor(dmg * buff.amount);

                boolean hit = t.fx.avd || hitRoll(u.acc, t.def.avoid);
                if (hit) {
                    double before = t.hp;
                    t.hp = Math.max(0, t.hp - dmg);
                    say("  - " + t.def.name + "의 Hp가 " + (long) before + " -> " + (long) t.hp + "로 줄어듬");
                    if (sk != null && sk.cc != null) applyCc(t.cc, t.fx, sk.cc, -1);
                    if (t.hp == 0) {
                        kill(j);
                        j--;
                        len--;
                    }
                } else {
                    if (sk != null && sk.cc != null) applyCc(t.cc, t.fx, sk.cc, -1);
                    say("  - " + t.def.name + "이(가) 회피");
                }
            }
        }

        // 공격 스킬 선택. 쿨타임은 자원 검사 전에 설정된다 (Hunting.js:4183-4185).
        // 자원이 모자라면 null을 돌려주고 호출부가 기본 공격으로 대체한다 (Hunting.js:1014~1044)
        Act pickSkill(int sel) {
            int slot = -1;
            for (int i = 0; i < cdAtt.length; i++) if (cdAtt[i] == 0) { slot = i; break; }
            if (slot < 0) return null;
            Skill s = u.atk.get(slot);
            cdAtt[slot] = s.time;
            if (!weaponOk(s)) return null;
            double[] c = costs(s, u.hp, u.mp, u.sp);
            if (c == null || !(c[0] < u.hp && c[1] <= u.mp && c[2] <= u.sp)) return null;

            Mob t = mobs.get(sel);
            double dmg = skillCalc(u.stat(s.kind), u.stat(s.subkind), s, t.def.def);
            if (dmg <= 0) dmg = 1;
            Act a = new Act();
            a.s = s; a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            a.cc = rollCc(s.cc);
            if (s.crit) {
                double chance = criChance(u.crit, t.def.crit);
                if (chance > 0) {
                    double cd = Math.floor(dmg * criMult(u.crit, t.def.crit));
                    if (R.nextDouble() * 100.0 <= chance) { dmg = cd; a.crit = true; }
                }
            }
            a.amount = dmg;
            return a;
        }

        // 기본 공격 데미지 (Hunting.js _JudgAttack). 크리티컬 여부는 lastCrit
        double attack(double att, double myCri, double tCri, double tDef) {
            double dmg = attCalc(att, tDef);
            if (dmg <= 0) dmg = 1;
            double chance = criChance(myCri, tCri);
            lastCrit = false;
            if (chance <= 0) return dmg;
            double cd = Math.floor(dmg * criMult(myCri, tCri));
            if (R.nextDouble() * 100.0 > chance) return dmg;
            lastCrit = true;
            return cd;
        }

        // ----- 몬스터 턴 -----
        void mobTurn(int i) {
            Mob m = mobs.get(i);
            if (m.cc.cont != 0) {
                if (m.cc.damage != 0) {
                    double before = m.hp;
                    double dmg = Math.floor(m.def.hp * m.cc.damage);
                    m.hp = Math.max(0, m.hp - dmg);
                    say("  - " + m.cc.name + "의 효과로 " + (long) dmg + " 데미지 발생");
                    say("  - " + m.def.name + "의 Hp가 " + (long) before + " -> " + (long) m.hp + "로 줄어듬");
                    if (m.hp == 0) { kill(i); return; }
                }
                m.fx.clear();
                if (!m.cc.effect.isEmpty()) m.fx.parse(m.cc.effect);
                m.cc.cont--;
                if (m.fx.dth) {
                    m.cc.deathcount--;
                    if (m.cc.deathcount == 0) {
                        say("  - " + m.cc.name + "의 효과로 " + m.def.name + "는 즉사 합니다.");
                        kill(i);
                        return;
                    }
                    say("  - " + m.cc.name + " 효과의 남은 카운터 : " + m.cc.deathcount);
                }
            } else {
                resetCc(m.cc);
                m.fx.clear();
            }

            Act heal = m.fx.skl ? null : judgeMobHeal(m);
            Act cure = null;
            if (!m.fx.skl && heal == null) cure = judgeMobCure(m);
            if (heal != null) applyMobHeal(m, heal);
            else if (cure != null) applyMobCure(m, cure);
            else mobAttack(i, m);
        }

        Act judgeMobHeal(Mob m) {
            if (m.def.skillRate <= R.nextDouble() * 100.0) return null;
            List<Skill> list = skillsOf(m.def, "heal", "revive");
            if (list.isEmpty()) return null;
            Skill s = list.get(R.nextInt(list.size()));
            int healCount = s.count;
            Act a = new Act();
            a.s = s;
            if (s.type.equals("heal")) {
                List<Integer> targets = new ArrayList<>(), untarget = new ArrayList<>();
                for (int h = 0; h < mobs.size(); h++) {
                    Mob hm = mobs.get(h);
                    double pct = Math.floor(hm.hp / hm.def.hp * 100.0);
                    if (pct <= MOB_HEAL_PCT) targets.add(h); else untarget.add(h);
                }
                if (targets.isEmpty()) return null;
                if (targets.size() > healCount) {
                    while (targets.size() > healCount) targets.remove(R.nextInt(targets.size()));
                } else {
                    for (int k = 0; k < healCount - targets.size() && !untarget.isEmpty(); k++) {
                        targets.add(untarget.remove(R.nextInt(untarget.size())));
                    }
                }
                a.targets = targets;
            } else {
                for (int k = 0; k < healCount && !retired.isEmpty(); k++) {
                    a.revives.add(retired.remove(R.nextInt(retired.size())));
                }
                if (a.revives.isEmpty()) return null;
            }
            double[] c = costs(s, m.hp, m.mp, m.sp);
            if (c == null || !(c[0] <= m.hp && c[1] <= m.mp && c[2] <= m.sp)) return null;
            a.amount = Math.floor(baseStat(m.def, s.kind) * HEAL_RATE * s.effect);
            if (a.amount <= 0) a.amount = 1;
            a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            return a;
        }

        Act judgeMobCure(Mob m) {
            List<Skill> list = skillsOf(m.def, "remove");
            if (list.isEmpty()) return null;
            Skill s = list.get(R.nextInt(list.size()));
            List<Integer> cands = new ArrayList<>();
            for (int h = 0; h < mobs.size(); h++) if (!mobs.get(h).cc.name.isEmpty()) cands.add(h);
            if (cands.isEmpty()) return null;
            double[] c = costs(s, m.hp, m.mp, m.sp);
            if (c == null || !(c[0] <= m.hp && c[1] <= m.mp && c[2] <= m.sp)) return null;
            Act a = new Act();
            a.s = s; a.jude = true; a.target = cands.get(R.nextInt(cands.size()));
            a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            return a;
        }

        Act judgeMobSkill(Mob m) {
            if (m.def.skillRate <= R.nextDouble() * 100.0) return null;
            List<Skill> list = skillsOf(m.def, "damage");
            if (list.isEmpty()) return null;
            Skill s = list.get(R.nextInt(list.size()));
            double[] c = costs(s, m.hp, m.mp, m.sp);
            if (c == null || !(c[0] <= m.hp && c[1] <= m.mp && c[2] <= m.sp)) return null;

            double dmg = skillCalc(mobStat(m, s.kind), mobStat(m, s.subkind), s, u.def);
            if (dmg <= 0) dmg = 1;
            Act a = new Act();
            a.s = s; a.cHp = c[0]; a.cMp = c[1]; a.cSp = c[2];
            a.cc = rollCc(s.cc);
            double chance = criChance(m.def.crit, u.crit);
            if (s.crit && chance > 0) {
                double cd = Math.floor(dmg * criMult(m.def.crit, u.crit));
                if (R.nextDouble() * 100.0 <= chance) { dmg = cd; a.crit = true; }
            }
            a.amount = dmg;
            return a;
        }

        void applyMobHeal(Mob m, Act a) {
            m.hp -= a.cHp; m.mp -= a.cMp; m.sp -= a.cSp;
            say("  - [" + a.s.name + "] 스킬을 시전");
            if (a.s.type.equals("revive")) {
                for (Retired r : a.revives) {
                    Mob nm = new Mob(r.def);
                    nm.hp = a.amount; nm.mp = r.mp; nm.sp = r.sp; nm.counter = attMax;
                    mobs.add(nm);
                    say("  - " + r.def.name + "를 부활시키고 " + (long) a.amount + "을(를) 회복");
                }
            } else {
                for (int t : a.targets) {
                    Mob tm = mobs.get(t);
                    tm.hp += a.amount;
                    say("  - " + tm.def.name + "에게 " + (long) a.amount + "을(를) 회복");
                }
            }
        }

        void applyMobCure(Mob m, Act a) {
            m.hp -= a.cHp; m.mp -= a.cMp; m.sp -= a.cSp;
            say("  - [" + a.s.name + "] 스킬을 시전");
            if (a.s.range.equals("single")) {
                Mob t = mobs.get(a.target);
                say("  - " + t.def.name + "의 CC 제거");
                resetCc(t.cc); t.fx.clear();
            } else {
                for (Mob t : mobs) { say("  - " + t.def.name + "의 CC 제거"); resetCc(t.cc); t.fx.clear(); }
            }
        }

        // 몬스터 기본 공격 또는 스킬 (대상은 사용자 한 명)
        void mobAttack(int i, Mob m) {
            if (m.fx.att) {
                say("  - " + m.cc.name + "의 효과로 공격이 불가합니다.");
                return;
            }
            Act sk = m.fx.skl ? null : judgeMobSkill(m);
            if (sk != null) {
                m.hp -= sk.cHp; m.mp -= sk.cMp; m.sp -= sk.cSp;
                say("  - [" + sk.s.name + "] 스킬을 시전");
            }
            double dmg;
            if (sk != null) {
                if (sk.s.range.equals("single")) {
                    dmg = sk.amount;
                } else {
                    dmg = skillCalc(mobStat(m, sk.s.kind), mobStat(m, sk.s.subkind), sk.s, u.def);
                    if (sk.crit) dmg = Math.floor(dmg * criMult(m.def.crit, u.crit));
                    if (dmg <= 0) dmg = 1;
                }
            } else {
                dmg = attack(m.def.att, m.def.crit, u.crit, u.def);
                if (lastCrit) say("  - (크리티컬!!)");
            }
            say("  - " + m.def.name + "의 공격: " + u.name + "에게 " + (long) dmg + "데미지");

            boolean hit = uFx.avd || hitRoll(m.def.acc, u.avoid);
            if (hit) {
                double before = u.hp;
                u.hp = Math.max(0, u.hp - dmg);
                say("  - " + u.name + "의 Hp가 " + (long) before + " -> " + (long) u.hp + "로 줄어듬");
                if (sk != null && sk.cc != null) applyCc(uCc, uFx, sk.cc, i);
                if (u.hp == 0) say("  - " + u.name + "이(가) 정신을 잃었습니다");
            } else {
                if (sk != null && sk.cc != null) applyCc(uCc, uFx, sk.cc, i);
                say("  - " + u.name + "이(가) 회피");
            }
        }

        // CC 부여. 같은 즉사 CC가 걸려 있으면 카운터를 하나 줄인다 (Hunting.js _ApplyMobCC)
        void applyCc(Cc slot, Fx fx, Cc cc, int provo) {
            if (fx.dth) {
                cc.deathcount = slot.deathcount > 1 ? slot.deathcount - 1 : slot.deathcount;
                say("  - " + cc.name + "의 중복효과로 죽음의 선고 카운터를 하나 줄입니다.");
            }
            if (cc.effect.contains("provo")) cc.provo = provo;
            slot.assign(cc);
        }

        // 몬스터 처치: 룬/드랍, 도발 대상 번호 보정, 제거 (Hunting.js 1084행 부근)
        void kill(int j) {
            Mob t = mobs.get(j);
            say("  - " + t.def.name + "이(가) 제거됨");
            drop(t);
            if (uCc.provo == j) uCc.provo = NOT_PROVO;
            else if (uCc.provo > j) uCc.provo--;
            Retired r = new Retired();
            r.def = t.def; r.mp = t.mp; r.sp = t.sp;
            retired.add(r);
            mobs.remove(j);
        }

        void drop(Mob t) {
            boolean b = buff != null;
            for (Drop d : t.def.drops) {
                double rate = d.rate * (b ? buff.prob : 1.0);
                if (R.nextDouble() * 100.0 <= rate) {
                    itemDrops += d.count;
                    say("  - " + DB.sundries.getOrDefault(d.idx, "#" + d.idx) + "을(를) 획득하였습니다.");
                }
            }
            double rolled = t.def.runeMin + R.nextInt(t.def.runeMax - t.def.runeMin + 1);
            double rune = Math.floor(rolled * (b ? buff.obtain : 1.0) * runeMult);
            u.rune += rune;
            say("  - " + (long) rune + "Rune을 획득하였습니다.");
        }
    }

    static List<Skill> skillsOf(MobDef d, String... types) {
        List<Skill> l = new ArrayList<>();
        for (String id : d.skills) {
            Skill s = DB.skills.get(id);
            if (s == null) continue;
            for (String t : types) if (s.type.equals(t)) { l.add(s); break; }
        }
        return l;
    }

    static List<Skill> attackSlots(Race r) {
        List<Skill> l = new ArrayList<>();
        if (NO_SKILL) return l;
        List<String> ids = SKILL_OPT != null ? SKILL_OPT : Collections.singletonList(r.skill);
        for (String id : ids) {
            Skill s = DB.skills.get(id);
            if (s != null && l.size() < SKILL_SPACE) l.add(s);
        }
        return l;
    }

    static List<Skill> healSlots() {
        List<Skill> l = new ArrayList<>();
        for (String id : HEAL_OPT) {
            Skill s = DB.skills.get(id);
            if (s != null && l.size() < HEAL_SPACE) l.add(s);
        }
        return l;
    }

    // ---------- 경제 (Hunting.js 바깥 루프, 기존 시뮬레이터 로직) ----------
    static int[] rollBase() { // 스탯 생성: 각 5~18 (CharactorManager.js _RandStat)
        int[] b = new int[9];
        for (int i = 0; i < 9; i++) b[i] = 5 + R.nextInt(14);
        return b;
    }

    static long absorbCost(int n) { // docs/계산수치_목록.md 10-1, Object.js calcNextPruchaseStat
        long n1 = (n - 1 <= 0) ? 1 : n - 1;
        return (long) n * n1 * 50L * (n % 50 == 0 ? 3 : 1);
    }

    static int pickStat(Race r, int[] base) { // 실효 가치 / 중요도가 가장 낮은 스탯 (str~luk)
        int best = 0; double bestV = Double.MAX_VALUE;
        for (int i = 0; i < 6; i++) {
            double v = base[i] * r.inc[i] / IMP[i];
            if (v < bestV) { bestV = v; best = i; }
        }
        return best;
    }

    static BuffRow buffOf() {
        return RANK > 0 ? DB.buffs.get(RANK) : null;
    }

    static List<Mob> encounter(FieldDef f) {
        List<Mob> l = new ArrayList<>();
        if (TARGET.equals("mixed")) {
            int n = 1 + R.nextInt(f.mobcount); // Hunting.js _CreateMonster (Rand 1..mobcount)
            for (int i = 0; i < n; i++) {
                String idx = f.monsters.get(R.nextInt(f.monsters.size()));
                l.add(new Mob(mobDef(idx)));
            }
        } else {
            String idx = TARGET.equals("boss") ? f.boss : TARGET.equals("glia") ? "3" : TARGET;
            l.add(new Mob(mobDef(idx)));
        }
        return l;
    }

    static MobDef mobDef(String idx) {
        MobDef m = DB.mobs.get(idx);
        if (m == null) throw new IllegalArgumentException("몬스터 " + idx + "을(를) 찾을 수 없습니다.");
        return m;
    }

    // 승률 측정: 풀 회복 상태, 현재 장비와 포션 재고 기준
    static double measure(Race r, int[] base, int gear, int stock, FieldDef f) {
        int win = 0;
        for (int i = 0; i < TEST_FIGHTS; i++) {
            Hero h = new Hero(r, base, gear, stock);
            h.rune = 1e9;
            if (new Battle(h, encounter(f), buffOf(), false).run() == WIN) win++;
        }
        return 100.0 * win / TEST_FIGHTS;
    }

    static boolean needRest(Hero h) {
        if (REST_PCT <= 0) return false;
        if (h.hp * 100.0 / h.maxHp < REST_PCT) return true;
        if (REST_SP && !h.atk.isEmpty() && h.weaponOn) {
            for (Skill s : h.atk) {
                double[] c = costs(s, h.hp, h.mp, h.sp);
                if (c != null && c[1] <= h.mp && c[2] <= h.sp) return false;
            }
            return true;
        }
        return false;
    }

    // 활 종류는 화살이 남아 있으면 다시 장착한다 (기존 활 해제 후 재장착을 단순화한 정책)
    static void rearm(Hero h) {
        if (h.race.wkind.equals("fw") && !h.weaponOn) {
            boolean ok = ARROWS < 0 ? h.rune >= ARROW_COST : h.arrows > 0;
            if (ok) { h.weaponOn = true; h.calc(); }
        }
    }

    static void economy(Race r, Hero h) {
        if ((h.gear & 1) == 0 && h.rune >= BODY_COST) { h.rune -= BODY_COST; h.gear |= 1; }
        if ((h.gear & 2) == 0) {
            if (r.wkind.equals("fw")) {
                if (h.base[2] >= 12 && h.rune >= ARROW_COST) { h.rune -= ARROW_COST; h.gear |= 2; }
            } else if (h.base[1] >= 12 && h.rune >= SHIELD_COST) {
                h.rune -= SHIELD_COST; h.gear |= 2;
            }
        }
        if (POTION) while (h.potions < POTION_STOCK && h.rune >= POTION_COST) { h.rune -= POTION_COST; h.potions++; }
        while (h.absorbs < LIMIT_ABSORB && h.rune >= absorbCost(h.absorbs)) {
            h.rune -= absorbCost(h.absorbs);
            h.base[pickStat(r, h.base)]++;
            h.absorbs++;
        }
        h.calc();
    }

    static String resultName(int res) {
        return res == WIN ? "승리" : res == LOSE ? "패배(룬 손실)" : "도주(턴 초과)";
    }

    // ---------- 메인 ----------
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || Arrays.asList(args).contains("gui")) {
            SwingUtilities.invokeLater(HuntSim::launchGui);
            return;
        }
        parseArgs(args);
        try {
            runSimulation();
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.out.println("오류: " + e.getMessage());
            System.exit(1);
        }
    }

    static String resolveDbDir() {
        if (!DB_DIR.isEmpty()) return DB_DIR;
        for (String c : new String[]{"../../Resource/Kmjbot/DB", "../Resource/Kmjbot/DB", "Resource/Kmjbot/DB"}) {
            if (Files.exists(Paths.get(c, "Skill.txt"))) return c;
        }
        throw new IllegalStateException("DB 폴더를 찾을 수 없습니다. db=경로 옵션으로 지정하세요.");
    }

    static void runSimulation() throws Exception {
        R = new Random(SEED);
        DB = loadDb(resolveDbDir());
        FieldDef field = DB.fields.get("" + FIELD);
        if (field == null) throw new IllegalArgumentException("필드 " + FIELD + "을(를) 찾을 수 없습니다.");
        printConfig(field);

        boolean firstRace = true;
        Race[] allRaces = races();
        for (int ri = 0; ri < allRaces.length; ri++) {
            Race r = allRaces[ri];
            if (!RACE_OPT.equals("all") && !RACE_OPT.equals(r.name) && !RACE_OPT.equals(String.valueOf(ri + 1))) continue;
            double[][] agg = new double[CHECK.length][3]; // 승률, 흡수, 잔액
            int[] reached = new int[CHECK.length];
            long stoppedEarly = 0, fights = 0, wins = 0, loses = 0, flees = 0, rests = 0, items = 0;
            for (int c = 0; c < CHARS; c++) {
                int[] base = rollBase();
                Hero h = new Hero(r, base, GEAR_FORCE, 0);
                h.rune = START_RUNE - WEAPON_COST + QUEST_RUNE;
                int ci = 0;
                for (int f = 1; f <= MAX_FIGHTS; f++) {
                    rearm(h);
                    if (needRest(h) && h.rune >= LODGE_RUNE) {
                        h.rune -= LODGE_RUNE;
                        h.restore();
                        rests++;
                    }
                    if (h.hp <= 0) { stoppedEarly++; break; } // 체력이 없으면 사냥 불가 (Hunting.js _Start)
                    // 체력이 부족한데 숙박비도 없으면 회복 수단이 없으므로 사냥을 멈춘다 (포션은 별도)
                    if (REST_PCT > 0 && h.hp * 100.0 / h.maxHp < REST_PCT && h.rune < LODGE_RUNE && !(POTION && h.potions > 0)) { stoppedEarly++; break; }

                    boolean tr = TRACE > 0 && firstRace && c == 0 && f <= TRACE;
                    Battle b = new Battle(h, encounter(field), buffOf(), tr);
                    b.runeMult = f <= EARLY_FIGHTS ? EARLY_MULT : 1;
                    if (tr) System.out.println("--- 제" + f + "전투 (룬 " + (long) h.rune + ", HP " + (long) h.hp + "/" + (long) h.maxHp + ") ---");
                    int res = b.run();
                    if (tr) {
                        System.out.print(b.log);
                        System.out.println("  => " + resultName(res) + ", 남은 HP " + (long) h.hp + ", 룬 " + (long) h.rune);
                        System.out.println();
                    }
                    fights++; items += b.itemDrops;
                    if (res == WIN) wins++; else if (res == LOSE) loses++; else flees++;

                    economy(r, h);
                    if (ci < CHECK.length && f == CHECK[ci]) {
                        agg[ci][0] += measure(r, h.base, h.gear, h.potions, field);
                        agg[ci][1] += h.absorbs;
                        agg[ci][2] += h.rune;
                        reached[ci]++;
                        ci++;
                    }
                }
            }
            System.out.println("== " + r.name + " (대상: " + TARGET + ", 필드: " + field.name + ", 캐릭터 " + CHARS + "명) ==");
            System.out.println("  전투수    승률(풀회복)    흡수    룬잔액");
            for (int i = 0; i < CHECK.length; i++) {
                int k = reached[i];
                String reach = "도달 " + k + "/" + CHARS + "명";
                if (k == 0) { System.out.printf("  %5d    (%s)%n", CHECK[i], reach); continue; }
                System.out.printf("  %5d    %6.1f%%    %5.1f   %7.0f   (%s)%n", CHECK[i], agg[i][0] / k, agg[i][1] / k, agg[i][2] / k, reach);
            }
            System.out.println("  중도 중단: " + stoppedEarly + "/" + CHARS + "명 (체력 0, 또는 체력 부족 + 숙박비 부족). 평균은 도달한 캐릭터만 계산");
            if (fights > 0) {
                System.out.printf("  성장 구간 %d전투: 승리 %.1f%% / 패배 %.1f%% / 도주 %.1f%%, 숙박 %.2f회/캐릭터, 아이템 드랍 %.2f개/전투%n",
                        fights, 100.0 * wins / fights, 100.0 * loses / fights, 100.0 * flees / fights,
                        (double) rests / CHARS, (double) items / fights);
            }
            System.out.println();
            firstRace = false;
        }
    }

    static Race[] races() {
        // Species.txt (docs/종족.md 10-1 최종안), WearItem.txt 샘플 무기. 스킬은 Skill.txt 인덱스
        return new Race[]{
            new Race("에레인", new double[]{1.3, 1.5, 1.0, 1.1, 0.6, 1.1}, "1", "nw", 5, 0, 2, 0, 0, 0, false),
            new Race("메르디안", new double[]{1.5, 1.3, 0.8, 1.0, 0.6, 1.4}, "4", "nw", 7, 0, 0, 0, 1, 0, false),
            new Race("탄", new double[]{0.9, 1.0, 1.4, 1.4, 0.6, 1.3}, "5", "fw", 3, 0, 0, 2, 0, 3, false),
            new Race("바덴", new double[]{0.8, 1.1, 0.8, 1.3, 1.6, 1.0}, "2", "mw", 1, 6, 0, 0, 0, 0, true),
        };
    }

    // ---------- DB 로더 (JSON) ----------
    static Db loadDb(String dir) throws Exception {
        Db d = new Db();
        for (Object o : readList(dir, "Skill.txt")) {
            Map<String, Object> m = map(o);
            Skill s = new Skill();
            s.idx = str(m.get("index")); s.name = str(m.get("name"));
            s.kind = str(m.get("kind")); s.subkind = str(m.get("subkind")); s.type = str(m.get("type"));
            s.weapon = str(m.get("weapon")); s.range = str(m.get("range"));
            s.count = (int) num(str(m.get("count")));
            s.needhp = str(m.get("needhp")); s.needmp = str(m.get("needmp")); s.needsp = str(m.get("needsp"));
            s.crit = str(m.get("iscritical")).equals("T");
            s.effect = num(str(m.get("effect")));
            s.cc = str(m.get("cc"));
            s.time = (int) num(str(m.get("time")));
            d.skills.put(s.idx, s);
        }
        for (Object o : readList(dir, "CC.txt")) {
            Map<String, Object> m = map(o);
            CcDef c = new CcDef();
            c.name = str(m.get("name")); c.effect = str(m.get("effect"));
            c.hit = num(str(m.get("hit"))); c.damage = num(str(m.get("damage")));
            c.slow = num(str(m.get("slowrate"))); c.cont = (int) num(str(m.get("continue")));
            d.ccs.put(str(m.get("index")), c);
        }
        for (Object o : readList(dir, "Monster.txt")) {
            Map<String, Object> m = map(o);
            MobDef md = new MobDef();
            md.idx = str(m.get("index")); md.name = str(m.get("name"));
            String[] rr = str(m.get("droprune")).split("~");
            md.runeMin = (int) num(rr[0]);
            md.runeMax = rr.length > 1 ? (int) num(rr[1]) : md.runeMin;
            Map<String, Object> ab = map(m.get("ability"));
            md.att = num(str(ab.get("attack"))); md.magic = num(str(ab.get("magic")));
            md.def = num(str(ab.get("defense"))); md.atkspd = num(str(ab.get("atkspeed")));
            md.acc = num(str(ab.get("accuracy"))); md.avoid = num(str(ab.get("avoid")));
            md.crit = num(str(ab.get("critical"))); md.hp = num(str(ab.get("hp")));
            md.mp = num(str(ab.get("mp"))); md.sp = num(str(ab.get("sp")));
            for (Object s : list(m.get("skill"))) md.skills.add(str(s));
            md.skillRate = num(str(m.get("skillrate")));
            for (Object x : list(m.get("dropItem"))) {
                Map<String, Object> dm = map(x);
                Drop dr = new Drop();
                dr.idx = str(dm.get("itemIdx")); dr.count = (int) num(str(dm.get("count")));
                dr.rate = num(str(dm.get("droprate")));
                md.drops.add(dr);
            }
            d.mobs.put(md.idx, md);
        }
        for (Object o : readList(dir, "Field.txt")) {
            Map<String, Object> m = map(o);
            FieldDef f = new FieldDef();
            f.idx = str(m.get("index")); f.name = str(m.get("name")); f.boss = str(m.get("boss"));
            f.mobcount = (int) num(str(m.get("mobcount")));
            for (Object s : list(m.get("monster"))) f.monsters.add(str(s));
            d.fields.put(f.idx, f);
        }
        for (Object o : readList(dir, "BattleBuff.txt")) {
            Map<String, Object> m = map(o);
            BuffRow b = new BuffRow();
            b.obtain = num(str(m.get("obtainrune"))); b.prob = num(str(m.get("probability")));
            b.amount = num(str(m.get("amount")));
            d.buffs.put((int) num(str(m.get("rank"))), b);
        }
        for (Object o : readList(dir, "FunctionalityItem.txt")) {
            Map<String, Object> m = map(o);
            Potion p = new Potion();
            p.name = str(m.get("name")); p.kind = str(m.get("kind"));
            p.amount = (int) num(str(m.get("amount")));
            d.potions.put(str(m.get("index")), p);
        }
        for (Object o : readList(dir, "SundryItem.txt")) {
            Map<String, Object> m = map(o);
            d.sundries.put(str(m.get("index")), str(m.get("name")));
        }
        return d;
    }

    static List<Object> readList(String dir, String file) throws Exception {
        String text = new String(Files.readAllBytes(Paths.get(dir, file)), StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) text = text.substring(1);
        return list(new Json(text).value());
    }

    static String str(Object o) { return o == null ? "" : o.toString(); }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) { return o == null ? new HashMap<>() : (Map<String, Object>) o; }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o) { return o == null ? new ArrayList<>() : (List<Object>) o; }

    // 최소 JSON 파서 (문자열, 객체, 배열, 숫자/리터럴은 원문 문자열로 반환)
    static class Json {
        final String s;
        int p;
        Json(String s) { this.s = s; }

        void ws() { while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++; }

        Object value() {
            ws();
            char c = s.charAt(p);
            if (c == '{') {
                p++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (s.charAt(p) == '}') { p++; return m; }
                while (true) {
                    ws();
                    String k = (String) value();
                    ws(); p++; // ':'
                    m.put(k, value());
                    ws();
                    if (s.charAt(p++) == '}') return m;
                }
            }
            if (c == '[') {
                p++;
                List<Object> l = new ArrayList<>();
                ws();
                if (s.charAt(p) == ']') { p++; return l; }
                while (true) {
                    l.add(value());
                    ws();
                    if (s.charAt(p++) == ']') return l;
                }
            }
            if (c == '"') return string();
            int st = p;
            while (p < s.length() && ",}] \t\r\n".indexOf(s.charAt(p)) < 0) p++;
            return s.substring(st, p);
        }

        String string() {
            p++;
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = s.charAt(p++);
                if (c == '"') return b.toString();
                if (c != '\\') { b.append(c); continue; }
                char e = s.charAt(p++);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(p, p + 4), 16)); p += 4; break;
                    default: b.append(e);
                }
            }
        }
    }

    // ---------- 옵션 ----------
    static List<String> parseIds(String v) {
        List<String> l = new ArrayList<>();
        for (String t : v.split(",")) {
            String x = t.trim();
            if (x.isEmpty() || x.equals("0") || x.equals("none")) continue;
            l.add(x);
        }
        return l;
    }

    static void parseArgs(String[] args) {
        for (String a : args) {
            String[] kv = a.split("=", 2);
            if (kv.length != 2) continue;
            String k = kv[0].trim(), v = kv[1].trim();
            switch (k) {
                case "db": DB_DIR = v; break;
                case "chars": CHARS = Integer.parseInt(v); break;
                case "test": TEST_FIGHTS = Integer.parseInt(v); break;
                case "fights": MAX_FIGHTS = Integer.parseInt(v); break;
                case "check": {
                    String[] parts = v.split(",");
                    CHECK = new int[parts.length];
                    for (int i = 0; i < parts.length; i++) CHECK[i] = Integer.parseInt(parts[i].trim());
                    break;
                }
                case "start": START_RUNE = Long.parseLong(v); break;
                case "quest": QUEST_RUNE = Long.parseLong(v); break;
                case "die": DIE_RUNE = Integer.parseInt(v); break;
                case "field": FIELD = Integer.parseInt(v); break;
                case "race": RACE_OPT = v; break;
                case "target": TARGET = v; break;
                case "skill": SKILL_OPT = v.isEmpty() ? null : parseIds(v); break;
                case "heal": HEAL_OPT = parseIds(v); break;
                case "healpct": HEAL_PCT = Integer.parseInt(v); break;
                case "cure": CURE_OPT = v.isEmpty() ? "0" : v; break;
                case "potion": POTION = v.equals("1"); break;
                case "potionpct": POTION_PCT = Integer.parseInt(v); break;
                case "rest": REST_PCT = Integer.parseInt(v); break;
                case "restsp": REST_SP = v.equals("1"); break;
                case "lodge": LODGE_RUNE = Integer.parseInt(v); break;
                case "arrows": ARROWS = Integer.parseInt(v); break;
                case "noskill": NO_SKILL = v.equals("1"); break;
                case "gear": GEAR_FORCE = Integer.parseInt(v); break;
                case "early": EARLY_FIGHTS = Integer.parseInt(v); break;
                case "mult": EARLY_MULT = Integer.parseInt(v); break;
                case "rank": RANK = Integer.parseInt(v); break;
                case "trace": TRACE = Integer.parseInt(v); break;
                case "seed": SEED = Long.parseLong(v); break;
                default: System.out.println("알 수 없는 옵션: " + k);
            }
        }
    }

    static void printConfig(FieldDef f) {
        System.out.println("[설정] chars=" + CHARS + " test=" + TEST_FIGHTS + " fights=" + MAX_FIGHTS
                + " quest=" + QUEST_RUNE + " die=" + DIE_RUNE + " field=" + f.idx + "(" + f.name + ")"
                + " target=" + TARGET + " skill=" + (SKILL_OPT == null ? "종족기본" : SKILL_OPT)
                + " heal=" + HEAL_OPT + "/" + HEAL_PCT + "% cure=" + CURE_OPT
                + " potion=" + POTION + "(" + POTION_PCT + "%) rest=" + REST_PCT + "%/" + LODGE_RUNE + "룬 restsp=" + REST_SP
                + " arrows=" + (ARROWS < 0 ? "발당 1룬" : String.valueOf(ARROWS))
                + " rank=" + RANK + " gear=" + GEAR_FORCE + " early=" + EARLY_FIGHTS + "x" + EARLY_MULT
                + " seed=" + SEED);
        System.out.println();
    }

    // ---------- GUI ----------
    static void launchGui() {
        JFrame frame = new JFrame("사냥 밸런스 시뮬레이터");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        String[][] defs = {
            {"chars", "300", "캐릭터 수"},
            {"test", "300", "측정 전투 수"},
            {"fights", "800", "성장 전투 수"},
            {"check", "50,100,200,400,800", "측정 시점 (쉼표)"},
            {"start", "1000", "시작 룬"},
            {"quest", "0", "초반 퀘스트 룬 (16000 = Q1~Q13)"},
            {"die", "100", "패배 시 룬 손실"},
            {"early", "0", "초반 룬 배수 적용 전투 수"},
            {"mult", "1", "초반 룬 배수"},
            {"skill", "", "공격 스킬 번호 (쉼표, 비우면 종족 기본)"},
            {"heal", "0", "회복 스킬 번호 (0: 없음)"},
            {"healpct", "50", "회복 스킬 사용 HP %"},
            {"cure", "0", "정화 스킬 번호 (0: 없음)"},
            {"rest", "50", "숙박 HP % (0: 숙박 안 함)"},
            {"restsp", "1", "스킬 SP/MP 부족 시 숙박 (1: 사용, 0: HP만)"},
            {"lodge", "50", "숙박 비용 (룬)"},
            {"arrows", "-1", "화살 (-1: 발당 1룬, N: 보유 N발)"},
            {"potionpct", "30", "포션 사용 HP %"},
            {"rank", "0", "결투장 랭킹 버프 (0: 없음)"},
            {"seed", "20260102", "난수 시드"},
        };
        Map<String, JTextField> fields = new LinkedHashMap<>();
        JPanel form = new JPanel(new GridLayout(0, 2, 6, 4));
        for (String[] d : defs) {
            JTextField tf = new JTextField(d[1], 12);
            fields.put(d[0], tf);
            form.add(new JLabel(d[2]));
            form.add(tf);
        }
        JCheckBox potion = new JCheckBox("약초 사용 (potion)", false);
        JCheckBox noskill = new JCheckBox("공격 스킬 미사용 (noskill)", false);
        JComboBox<String> gear = new JComboBox<>(new String[]{"0", "3"});

        // 사냥터와 대상은 DB(Field.txt, Monster.txt)에서 채운다
        JComboBox<Opt> fieldBox = new JComboBox<>();
        JComboBox<Opt> targetBox = new JComboBox<>();
        try {
            DB = loadDb(resolveDbDir());
            List<FieldDef> sorted = new ArrayList<>(DB.fields.values());
            sorted.sort(Comparator.comparingInt(f -> Integer.parseInt(f.idx)));
            for (FieldDef f : sorted) fieldBox.addItem(new Opt(f.idx + ". " + f.name, f.idx));
        } catch (Exception ex) {
            fieldBox.addItem(new Opt("DB를 읽지 못함: " + ex.getMessage(), "1"));
        }
        Runnable refreshTargets = () -> {
            targetBox.removeAllItems();
            Opt picked = (Opt) fieldBox.getSelectedItem();
            FieldDef f = picked == null ? null : DB.fields.get(picked.value);
            targetBox.addItem(new Opt("혼합 (필드 몹 1~" + (f == null ? 0 : f.mobcount) + "마리)", "mixed"));
            if (f != null && DB.mobs.containsKey(f.boss)) {
                targetBox.addItem(new Opt("필드 보스 1:1: " + mobLabel(f.boss), f.boss));
            }
            if (f != null) {
                for (String m : f.monsters) targetBox.addItem(new Opt("필드 몹 1:1: " + mobLabel(m), m));
            }
            List<MobDef> all = new ArrayList<>(DB.mobs.values());
            all.sort(Comparator.comparingInt(m -> Integer.parseInt(m.idx)));
            for (MobDef m : all) targetBox.addItem(new Opt("전체 몬스터 1:1: " + mobLabel(m.idx), m.idx));
        };
        fieldBox.addActionListener(e -> refreshTargets.run());
        refreshTargets.run();

        form.add(new JLabel("사냥터"));
        form.add(fieldBox);
        form.add(new JLabel("측정 대상"));
        form.add(targetBox);
        form.add(new JLabel("장비 (0: 구매, 3: 풀 장비)"));
        form.add(gear);

        JPanel checks = new JPanel(new GridLayout(0, 1));
        checks.add(potion); checks.add(noskill);

        JButton runBtn = new JButton("실행");
        JButton clearBtn = new JButton("결과 지우기");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.add(runBtn); buttons.add(clearBtn);

        // 옵션이 많아서 입력 영역은 스크롤로 감싸고, 실행/지우기 버튼은 항상 아래에 보이게 한다
        JPanel options = new JPanel(new BorderLayout(4, 8));
        options.add(form, BorderLayout.NORTH);
        options.add(checks, BorderLayout.CENTER);
        JScrollPane optionScroll = new JScrollPane(options);
        optionScroll.getVerticalScrollBar().setUnitIncrement(16);
        optionScroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel left = new JPanel(new BorderLayout(4, 8));
        left.add(optionScroll, BorderLayout.CENTER);
        left.add(buttons, BorderLayout.SOUTH);

        JTextArea output = new JTextArea();
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        JScrollPane scroll = new JScrollPane(output);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, scroll);
        split.setDividerLocation(360);
        frame.add(split);
        frame.setSize(1100, 720);
        frame.setLocationRelativeTo(null);

        clearBtn.addActionListener(e -> output.setText(""));
        runBtn.addActionListener(e -> {
            List<String> a = new ArrayList<>();
            for (Map.Entry<String, JTextField> en : fields.entrySet()) a.add(en.getKey() + "=" + en.getValue().getText().trim());
            a.add("potion=" + (potion.isSelected() ? "1" : "0"));
            a.add("noskill=" + (noskill.isSelected() ? "1" : "0"));
            a.add("gear=" + gear.getSelectedItem());
            a.add("field=" + ((Opt) fieldBox.getSelectedItem()).value);
            a.add("target=" + ((Opt) targetBox.getSelectedItem()).value);
            String[] args = a.toArray(new String[0]);

            runBtn.setEnabled(false);
            output.setText("");
            new Thread(() -> runWithOutput(args,
                    s -> SwingUtilities.invokeLater(() -> { output.append(s); output.setCaretPosition(output.getDocument().getLength()); }),
                    () -> SwingUtilities.invokeLater(() -> runBtn.setEnabled(true)))).start();
        });

        frame.setVisible(true);
    }

    // 콤보 박스 항목: 화면에는 label, 실행 옵션에는 value를 넘긴다
    static class Opt {
        final String label, value;
        Opt(String label, String value) { this.label = label; this.value = value; }
        @Override public String toString() { return label; }
    }

    static String mobLabel(String idx) {
        MobDef m = DB.mobs.get(idx);
        return (m == null ? "?" : m.name) + " (" + idx + ")";
    }

    // 콘솔 출력을 GUI로 넘긴다. 줄 단위로 sink에 전달한다.
    static void runWithOutput(String[] args, java.util.function.Consumer<String> sink, Runnable done) {
        PrintStream old = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        OutputStream lineSink = new OutputStream() {
            @Override public void write(int b) {
                buf.write(b);
                if (b == '\n') { sink.accept(buf.toString(StandardCharsets.UTF_8)); buf.reset(); }
            }
            @Override public void flush() {
                if (buf.size() > 0) { sink.accept(buf.toString(StandardCharsets.UTF_8)); buf.reset(); }
            }
        };
        PrintStream ps = new PrintStream(lineSink, true, StandardCharsets.UTF_8);
        System.setOut(ps);
        try {
            parseArgs(args);
            runSimulation();
        } catch (Exception ex) {
            System.out.println("오류: " + ex);
        } finally {
            ps.flush();
            System.setOut(old);
            done.run();
        }
    }
}
