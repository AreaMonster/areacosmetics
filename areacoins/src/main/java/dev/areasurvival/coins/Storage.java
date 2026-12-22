package dev.areasurvival.coins;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** The balances in MySQL/MariaDB or SQLite. Only ever used from the plugin's database thread. */
final class Storage implements AutoCloseable {
    enum Status { DONE, NOT_ENOUGH, ALREADY, WAITING }

    /** WAITING: the player has never joined, so it's kept under the name. */
    record Result(Status status, UUID player, long balance) {}
    record Joined(long balance, long away) {}
    record Entry(long change, String reason, long time) {}
    record Rank(UUID player, String group) {}
    record News(UUID player, long change, String reason) {}
    private interface Work<T> { T run() throws SQLException; }

    private static final int RETRY_AFTER = 10_000;
    private final String url, prefix;
    private final Properties login;
    private final boolean file;
    /** Marks rows that this server wrote, so it doesn't report them twice. */
    private final String origin = UUID.randomUUID().toString().substring(0, 8);
    private Connection con;
    private long downUntil, lastRow = -1;

    private Storage(String url, Properties login, String prefix, boolean file) {
        this.url = url;
        this.login = login;
        this.prefix = prefix;
        this.file = file;
    }

    static Storage mysql(String address, String database, String user, String password, String prefix) {
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password);
        p.setProperty("connectTimeout", "3000");
        p.setProperty("socketTimeout", "5000");
        p.setProperty("sslMode", "PREFERRED");
        p.setProperty("allowPublicKeyRetrieval", "true");
        p.setProperty("useAffectedRows", "false");
        return new Storage("jdbc:mysql://" + (address.contains(":") ? address : address + ":3306") + "/" + database, p, prefix, false);
    }

    static Storage file(java.io.File f, String prefix) { return new Storage("jdbc:sqlite:" + f.getAbsolutePath(), new Properties(), prefix, true); }

    boolean isFile() { return file; }

    // ------------------------------------------------------------------ connection

    private Connection open() throws SQLException {
        if (con != null && !con.isClosed()) return con;
        // Don't make everyone wait for the timeout again and again while the database is down
        if (System.currentTimeMillis() < downUntil) throw new SQLException("the database can't be reached", "08001");
        try {
            Class.forName(file ? "org.sqlite.JDBC" : "com.mysql.cj.jdbc.Driver");
            con = DriverManager.getConnection(url, login);
            con.setAutoCommit(false);
            if (!file) con.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            tables();
            return con;
        } catch (ClassNotFoundException e) {
            throw new SQLException("this server has no database driver", e);
        } catch (SQLException e) {
            drop();
            downUntil = System.currentTimeMillis() + RETRY_AFTER;
            throw e;
        }
    }

    private void tables() throws SQLException {
        String id = file ? "INTEGER PRIMARY KEY AUTOINCREMENT" : "BIGINT AUTO_INCREMENT PRIMARY KEY", end = file ? "" : " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        try (var s = con.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS " + prefix + "players (uuid CHAR(36) PRIMARY KEY, name VARCHAR(32), lname VARCHAR(32), balance BIGINT NOT NULL DEFAULT 0, seen BIGINT NOT NULL DEFAULT 0)" + end);
            s.execute("CREATE TABLE IF NOT EXISTS " + prefix + "log (id " + id + ", uuid CHAR(36) NOT NULL, amount BIGINT NOT NULL, reason VARCHAR(100) NOT NULL, ref VARCHAR(100) UNIQUE, origin CHAR(8) NOT NULL, time BIGINT NOT NULL)" + end);
            s.execute("CREATE TABLE IF NOT EXISTS " + prefix + "settings (name VARCHAR(32) PRIMARY KEY, value VARCHAR(500) NOT NULL)" + end);
            s.execute("CREATE TABLE IF NOT EXISTS " + prefix + "ranks (id " + id + ", uuid CHAR(36) NOT NULL, grp VARCHAR(64) NOT NULL, ref VARCHAR(191) UNIQUE, told INT NOT NULL DEFAULT 0, time BIGINT NOT NULL)" + end);
            s.execute("CREATE TABLE IF NOT EXISTS " + prefix + "waiting (id " + id + ", lname VARCHAR(32) NOT NULL, amount BIGINT NOT NULL, reason VARCHAR(100) NOT NULL, ref VARCHAR(100) UNIQUE)" + end);
        }
        con.commit();
    }

    private void drop() {
        if (con != null) try { con.close(); } catch (SQLException ignored) { }
        con = null;
    }

    /** All or nothing. Two servers changing the same player at once can deadlock, then the database wants it done again. */
    private <T> T all(Work<T> w) throws SQLException {
        for (int attempt = 1; ; attempt++) {
            boolean had = con != null, committing = false;
            open();
            try {
                T out = w.run();
                committing = true;
                con.commit();
                return out;
            } catch (SQLException e) {
                String state = String.valueOf(e.getSQLState());
                boolean lost = !file && (state.startsWith("08") || con.isClosed() || !valid());
                if (lost) drop(); else con.rollback();
                // A connection that sat idle overnight is gone before the first statement, so it is safe to repeat
                boolean again = state.startsWith("40") || lost && had && attempt == 1 && !committing;
                if (!again || attempt >= 12) throw e;
                try { Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextInt(5, 10 + attempt * 8)); }
                catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
            }
        }
    }

    private boolean valid() { try { return con.isValid(2); } catch (SQLException e) { return false; } }

    private PreparedStatement sql(String q, Object... args) throws SQLException {
        PreparedStatement s = con.prepareStatement(q.replace("{", prefix).replace("}", ""));
        for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i] instanceof UUID u ? u.toString() : args[i]);
        return s;
    }

    private int run(String q, Object... args) throws SQLException { try (var s = sql(q, args)) { return s.executeUpdate(); } }

    private Object one(String q, Object... args) throws SQLException {
        try (var s = sql(q, args); ResultSet r = s.executeQuery()) { return r.next() ? r.getObject(1) : null; }
    }

    private static boolean duplicate(SQLException e) {
        return e instanceof SQLIntegrityConstraintViolationException || String.valueOf(e.getMessage()).contains("UNIQUE constraint failed");
    }

    private static String cut(String s, int n) { return s == null ? "" : s.length() <= n ? s : s.substring(0, n); }

    // ------------------------------------------------------------------ inside a transaction

    private long now(UUID p) throws SQLException { return one("SELECT balance FROM {players} WHERE uuid=?", p) instanceof Number n ? n.longValue() : 0; }

    private void row(UUID p) throws SQLException {
        run((file ? "INSERT OR IGNORE" : "INSERT IGNORE") + " INTO {players} (uuid) VALUES (?)", p);
    }

    /** False if something with this ref was already booked. */
    private boolean book(UUID p, long amount, String reason, String ref) throws SQLException {
        try {
            run("INSERT INTO {log} (uuid, amount, reason, ref, origin, time) VALUES (?,?,?,?,?,?)", p, amount, cut(reason, 100), ref, origin, System.currentTimeMillis());
            return true;
        } catch (SQLException e) {
            if (ref != null && duplicate(e)) return false;
            throw e;
        }
    }

    // ------------------------------------------------------------------ what the plugin uses

    long balance(UUID p) throws SQLException { return all(() -> now(p)); }

    /** @param here the player is on this server and is told right away */
    Result change(UUID p, long amount, String reason, String ref, boolean here) throws SQLException {
        return all(() -> {
            if (amount >= 0) {
                row(p);
                run("UPDATE {players} SET balance=balance+? WHERE uuid=?", amount, p);
            } else if (run("UPDATE {players} SET balance=balance-? WHERE uuid=? AND balance>=?", -amount, p, -amount) == 0) {
                return new Result(Status.NOT_ENOUGH, p, now(p));
            }
            if (!book(p, amount, reason, ref)) {
                con.rollback();
                return new Result(Status.ALREADY, p, now(p));
            }
            run("UPDATE {players} SET seen=balance WHERE uuid=?" + (here ? "" : " AND seen>balance"), p);
            return new Result(Status.DONE, p, now(p));
        });
    }

    /** For votes: only the name is known, and the player may never have joined. */
    Result giveByName(String name, UUID online, long amount, String reason, String ref) throws SQLException {
        UUID p = online != null ? online : find(name);
        if (p != null) return change(p, amount, reason, ref, online != null);
        return all(() -> {
            if (ref != null && one("SELECT id FROM {log} WHERE ref=?", ref) != null) return new Result(Status.ALREADY, null, 0);
            try {
                run("INSERT INTO {waiting} (lname, amount, reason, ref) VALUES (?,?,?,?)", name.toLowerCase(Locale.ROOT), amount, cut(reason, 100), ref);
            } catch (SQLException e) {
                if (ref == null || !duplicate(e)) throw e;
                con.rollback();
                return new Result(Status.ALREADY, null, 0);
            }
            return new Result(Status.WAITING, null, amount);
        });
    }

    Result set(UUID p, long amount, String reason, boolean here) throws SQLException {
        return all(() -> {
            row(p);
            long before = one("SELECT balance FROM {players} WHERE uuid=?" + (file ? "" : " FOR UPDATE"), p) instanceof Number n ? n.longValue() : 0;
            run("UPDATE {players} SET balance=? WHERE uuid=?", amount, p);
            run("UPDATE {players} SET seen=balance WHERE uuid=?" + (here ? "" : " AND seen>balance"), p);
            book(p, amount - before, reason, null);
            return new Result(Status.DONE, p, amount);
        });
    }

    UUID find(String name) throws SQLException {
        return all(() -> one("SELECT uuid FROM {players} WHERE lname=?", name.toLowerCase(Locale.ROOT)) instanceof String s ? UUID.fromString(s) : null);
    }

    /** Remembers the name, pays out what was waiting for it, and says how much came in while the player was away. */
    Joined joined(UUID p, String name) throws SQLException {
        String l = name.toLowerCase(Locale.ROOT);
        return all(() -> {
            row(p);
            run("UPDATE {players} SET name=NULL, lname=NULL WHERE lname=? AND uuid<>?", l, p); // someone else had this name before
            run("UPDATE {players} SET name=?, lname=? WHERE uuid=?", name, l, p);
            record Wait(long id, long amount, String reason, String ref) {}
            List<Wait> waiting = new ArrayList<>();
            try (var s = sql("SELECT id, amount, reason, ref FROM {waiting} WHERE lname=?", l); ResultSet r = s.executeQuery()) {
                while (r.next()) waiting.add(new Wait(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4)));
            }
            for (Wait w : waiting) {
                if (run("DELETE FROM {waiting} WHERE id=?", w.id) == 0) continue; // another server was faster
                run("UPDATE {players} SET balance=balance+? WHERE uuid=?", w.amount, p);
                book(p, w.amount, w.reason, w.ref);
            }
            long balance = now(p), seen = one("SELECT seen FROM {players} WHERE uuid=?", p) instanceof Number n ? n.longValue() : 0;
            run("UPDATE {players} SET seen=balance WHERE uuid=?", p);
            return new Joined(balance, Math.max(0, balance - seen));
        });
    }

    /** Balances of these players, and what other servers gave them since the last call. */
    List<News> poll(Collection<UUID> players, Map<UUID, Long> balances) throws SQLException {
        return all(() -> {
            balances.clear();
            List<News> news = new ArrayList<>();
            if (lastRow < 0) lastRow = one("SELECT MAX(id) FROM {log}") instanceof Number n ? n.longValue() : 0;
            if (players.isEmpty()) {
                lastRow = one("SELECT MAX(id) FROM {log}") instanceof Number n ? n.longValue() : 0;
                return news;
            }
            Object[] ids = players.stream().map(UUID::toString).toArray();
            String in = "(" + "?,".repeat(ids.length - 1) + "?)";
            try (var s = sql("SELECT uuid, balance FROM {players} WHERE uuid IN " + in, ids); ResultSet r = s.executeQuery()) {
                while (r.next()) balances.put(UUID.fromString(r.getString(1)), r.getLong(2));
            }
            long top = lastRow;
            try (var s = sql("SELECT id, uuid, amount, reason, origin FROM {log} WHERE id>? ORDER BY id LIMIT 1000", lastRow); ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    top = r.getLong(1);
                    UUID p = UUID.fromString(r.getString(2));
                    if (!origin.equals(r.getString(5)) && balances.containsKey(p)) news.add(new News(p, r.getLong(3), r.getString(4)));
                }
            }
            for (UUID p : news.stream().map(News::player).distinct().toList()) run("UPDATE {players} SET seen=balance WHERE uuid=?", p);
            lastRow = top;
            return news;
        });
    }

    /** Keeps a bought rank until the player has been told, whichever server they are on. The same ref only counts once. */
    Void rankChanged(UUID p, String group, boolean add, String ref) throws SQLException {
        return all(() -> {
            if (add) run((file ? "INSERT OR IGNORE" : "INSERT IGNORE") + " INTO {ranks} (uuid, grp, ref, time) VALUES (?,?,?,?)", p, cut(group, 64), cut(ref, 191), System.currentTimeMillis());
            else run("UPDATE {ranks} SET told=1 WHERE uuid=? AND grp=? AND told=0", p, group); // refunded before they saw it
            return null;
        });
    }

    /** Ranks these players haven't been told about yet. Every one is handed out to one server only. */
    List<Rank> newRanks(Collection<UUID> players) throws SQLException {
        if (players.isEmpty()) return List.of();
        return all(() -> {
            record Row(long id, Rank rank) {}
            List<Row> found = new ArrayList<>();
            String in = "(" + "?,".repeat(players.size() - 1) + "?)";
            try (var s = sql("SELECT id, uuid, grp FROM {ranks} WHERE told=0 AND uuid IN " + in + " ORDER BY id", players.toArray()); ResultSet r = s.executeQuery()) {
                while (r.next()) found.add(new Row(r.getLong(1), new Rank(UUID.fromString(r.getString(2)), r.getString(3))));
            }
            List<Rank> out = new ArrayList<>();
            for (Row f : found) if (run("UPDATE {ranks} SET told=1 WHERE id=? AND told=0", f.id) == 1) out.add(f.rank);
            return out;
        });
    }

    /** Settings that all servers share. */
    String setting(String name) throws SQLException { return all(() -> (String) one("SELECT value FROM {settings} WHERE name=?", name)); }

    Void setting(String name, String value) throws SQLException {
        return all(() -> {
            run("DELETE FROM {settings} WHERE name=?", name);
            if (value != null) run("INSERT INTO {settings} (name, value) VALUES (?,?)", name, value);
            return null;
        });
    }

    List<Entry> history(UUID p, int n) throws SQLException {
        return all(() -> {
            List<Entry> out = new ArrayList<>();
            try (var s = sql("SELECT amount, reason, time FROM {log} WHERE uuid=? ORDER BY id DESC LIMIT " + n, p); ResultSet r = s.executeQuery()) {
                while (r.next()) out.add(new Entry(r.getLong(1), r.getString(2), r.getLong(3)));
            }
            return out;
        });
    }

    @Override public void close() { drop(); }
}
