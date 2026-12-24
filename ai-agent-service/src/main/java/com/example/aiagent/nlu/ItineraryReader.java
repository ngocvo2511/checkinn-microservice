package com.example.aiagent.nlu;

import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.Theme;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads itinerary requests with fixed rules, without a model. Patterns run on the accent-free text; words that only mean
 * something with their accents ("chợ" and "cho", "biển" and "biên") are checked against the original letters.
 */
public final class ItineraryReader {

    /** Canonical names of the catalog cities, and how people write them. */
    private static final List<String> CITIES = List.of("Hà Nội", "TP. Hồ Chí Minh", "Hải Phòng", "Huế", "Đà Nẵng", "Cần Thơ", "Hạ Long", "Cát Bà",
            "Sa Pa", "Hà Giang", "Đồng Văn", "Mộc Châu", "Mai Châu", "Ninh Bình", "Tam Đảo", "Sầm Sơn", "Cửa Lò", "Phong Nha", "Đồng Hới", "Hội An",
            "Quy Nhơn", "Nha Trang", "Cam Ranh", "Đà Lạt", "Phan Thiết", "Mũi Né", "Phan Rang", "Phú Quốc", "Vũng Tàu", "Côn Đảo", "Châu Đốc",
            "Long Xuyên", "Hà Tiên", "Rạch Giá", "Buôn Ma Thuột", "Pleiku", "Kon Tum", "Bến Tre", "Mỹ Tho", "Cà Mau");
    private static final Map<String, String> ALIASES = Map.of("hồ chí minh", "TP. Hồ Chí Minh", "sài gòn", "TP. Hồ Chí Minh", "tphcm", "TP. Hồ Chí Minh",
            "tp hcm", "TP. Hồ Chí Minh", "hcm", "TP. Hồ Chí Minh", "sapa", "Sa Pa", "buôn mê thuột", "Buôn Ma Thuột", "qui nhơn", "Quy Nhơn");
    private record City(String written, String name, Pattern pattern) {
    }
    private static final List<City> CITY_WORDS = cities();

    private static final String COUNT = "([0-9]{1,2}|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi)";
    /** The word before a date, not the one that closes a day count ("2 ngày từ 10/1"); "thứ ba ngày 12/1" is a weekday. */
    private static final String DATE_DAY = "(?:(?<=thu (?:[2-7]|hai|ba|tu|nam|sau|bay) )|(?<!" + COUNT + " ?))ngay";
    private static final Pattern DATE = word("(?:(?:bat dau|khoi hanh|khoang|tu|vao|den|toi|" + DATE_DAY + "|het|-) ?)*[0-9]{1,2}(?: ?(?:-|–|den|toi) ?(?:ngay )?[0-9]{1,2})?"
            + "(?:/[0-9]{1,2}(?:/[0-9]{2,4})?| thang [0-9]{1,2}(?:(?: nam|,|/)? ?[0-9]{4})?)");
    private static final Pattern DAY_NAME = word("(?:(?:bat dau|khoi hanh|tu|vao|luc) )*(?:(?:sang |trua |chieu |toi )?(?:hom nay|ngay mai|ngay kia)|sang mai|" + COUNT
            + " ngay nua|(?:hai ngay )?cuoi tuan(?: nay| sau| toi)?|(?:thu (?:[2-7]|hai|ba|tu|nam|sau|bay)|chu nhat)(?: tuan)?(?: nay| sau| toi)?)");
    private static final Pattern VAGUE_DATE = word("(?:(?:dau|giua|cuoi) )?(?:thang|tuan|nam) (?:sau|toi|nay|[0-9]{1,2})|(?:dau|giua|cuoi) thang|(?:dip |nghi )?(?:tet|le)(?: nguyen dan| am lich)?|ngay [0-9]{1,2}|mua (?:he|xuan|thu|dong)");
    private static final Pattern DAY_CHANGE = word("(them|bot|giam|rut(?: ngan)?)(?: di)? " + COUNT + " ngay");
    /** Moving the trip is not lengthening it; the new date has to be written out. */
    private static final Pattern SHIFT = word("(?:doi|lui|hoan)(?: ca)?(?: lich(?: trinh)?| chuyen(?: di)?| ngay)?(?: di)?(?: (?:lai|them|som|tre|muon|hon))+ " + COUNT + " ngay|(?:muon|som|tre) hon " + COUNT + " ngay");
    private static final Pattern DAYS = word("(?:trong |con |thanh |sang |xuong |len |tong )*" + COUNT + " ?ngay(?: ?(?:[0-9]{1,2}|" + COUNT.replace("[0-9]{1,2}|", "") + ") ?dem)?");
    private static final Pattern SHORT_DAYS = word("([0-9])n(?:[0-9]d)?");
    private static final Pattern WEEK = word("(?:trong )?(?:mot|1) tuan");

    private static final Pattern RELAXED = word("(?:di |theo nhip |nhip )?(?:thong tha|nhe nhang|cham rai|thu gian|tu tu|thoai mai|khong voi(?: vang)?|(?:di )?it diem(?: hon)?)(?: hon| thoi)?");
    private static final Pattern PACKED = word("(?:di |theo nhip |nhip )?(?:day dac|kin lich|day lich|nhieu diem|nhieu noi|tranh thu|di het|cang nhieu cang tot)(?: hon| nhat co the)?");
    private static final Pattern BALANCED = word("(?:di |theo nhip |nhip )?(?:vua phai|can bang|vua suc)(?: thoi)?");
    private static final Pattern NOT_PACKED = word("(?:khong|dung|bot)(?: xep| di| can| muon)?(?: qua)? (?:day dac|kin lich|day|day lich|nhieu diem|nhieu noi|dong|nhieu|gap|met)(?: qua)?");
    private static final Pattern NO_MEALS = word("(?:khong|dung|khoi|bo)(?: can| muon)?(?: xep| len| tinh| goi y)?(?: phan| lich)? (?:bua an|an uong|cac bua|quan an|bua)|(?:minh |toi )?(?:tu an|tu lo (?:bua an|an uong|chuyen an))");
    private static final Pattern MEALS = word("(?:them|kem|co|gom)(?: ca| luon| goi y| cac)* (?:bua an|an uong|quan an|cho an)");

    private static final String STOP = "(?=\\s*(?:[,.;!?()]|$)| (?:tu (?:ngay )?[0-9]|trong [0-9]|" + COUNT + " ngay|(?:nhung|roi|thoi|nhe|(?<!phong )nha(?! trang)|giup|khoi|ra khoi)(?![a-z])|di (?:$|[,.;!?])|di$|vao (?:lich|ngay|ke)|cho (?:minh|toi|em)|va (?:khong|thich|muon|di|uu|an|bo|them|ghe)|voi (?:nhip|muc)|(?:thich|uu tien|khong|luon|nua)(?![a-z])))";
    private static final Pattern INCLUDE = Pattern.compile("(?<![a-z])(?:nhat dinh (?:phai )?(?:di|ghe|den|co)|bat buoc (?:phai )?(?:di|ghe|den|co)|phai (?:di|ghe|den|co)|(?:muon |nho |co )?(?:ghe(?: tham| qua)?|tham(?! quan| khao))|bao gom|(?:muon )?them)(?: diem| dia diem| ca)? ([^,.;!?()]{2,80}?)" + STOP);
    private static final Pattern EXCLUDE = Pattern.compile("(?<![a-z])(?:(?:khong|dung)(?: muon| can)? (?:di|ghe|vao|den|tham(?! khao))(?: qua| tham)?|tru|bo|xoa|loai(?: bo)?|tranh)(?: diem| dia diem)? ([^,.;!?()]{2,80}?)" + STOP);
    /** Accents that make the verb what the pattern takes it for; accent-free typing is accepted as well. */
    private static final Map<String, String> VERB_ACCENTS = Map.of("bo", "bỏ", "tru", "trừ", "tranh", "tránh", "xoa", "xóa", "loai", "loại", "them", "thêm", "ghe", "ghé", "tham", "thăm");
    /** Closing particles that names contain with other accents: "Ngôi nhà", "Múa rối". */
    private static final Map<String, String> PARTICLES = Map.of("nha", "nha", "di", "đi", "roi", "rồi", "thoi", "thôi", "nhe", "nhé", "khoi", "khỏi", "nua", "nữa", "luon", "luôn", "khong", "không");
    private static final Pattern PARTICLE = Pattern.compile("(?<![a-z])(?:" + String.join("|", PARTICLES.keySet()) + ")(?![a-z])");
    private static final Pattern NOT_A_NAME = Pattern.compile("(?:[0-9].*|(?:" + COUNT + ") (?:ngay|diem|dem|cho).*|(?:nhieu|it|qua|xa|gan|voi|dau|an|bua|het|cung|mot minh|day|them|bot|gi|noi nao|cac bua|ong ba|ba con|ho hang|ban be|ban cu|nguoi than|gia dinh|bo me|phan|lich trinh|lich|ngay|qua dem|dem)(?![a-z]).*)");

    private static final Map<Theme, String> THEMES = themes();
    private static final Pattern DISLIKE = Pattern.compile("(?:khong|dung|it|chang)(?: (?:thich|muon|can|di|xem|ghe|qua|nhieu|me|quan tam|den))* ?$");
    private static final Pattern PROPER = Pattern.compile("(?:^|[\\s,])(?:ở|tại|đi|đến|tới|ra|vào|lên|xuống|du lịch|khám phá|O|o|di|den|toi|tai) ((?:\\p{Lu}[\\p{L}']*)(?: \\p{Lu}[\\p{L}']*){0,3})");
    private static final Pattern DEPARTURE = Pattern.compile("(?:xuất phát từ|khởi hành từ|xuat phat tu|khoi hanh tu|từ|tu) $");

    private static final Set<String> FILLERS = Set.copyOf(Arrays.asList(("minh toi tui em anh chi ban nhom gia dinh ca nha muon can dinh dang se hay giup cho voi nhe nha a oi da vang ok roi thi la nay kia do o tai den toi tu vao trong khoang "
            + "len lap lam tao xep sap goi y soan viet ve lich trinh ke hoach plan itinerary chuyen di choi du tham quan kham pha hanh tour dia diem cac nhung mot 1 co thich uu tien hon them doi sang thanh lai theo nhip kieu phong cach "
            + "nua va cung duoc khong xin chao gium ho thoi nhat rat me quan tam kham phan van hoa so ngay thanh pho tp tinh ra xem hop ly nhieu ghe tu tuc toan bo het chut "
            + "phai nhat dinh bao gom").split(" ")));

    /** One message in two aligned forms; what a rule has read is blanked so that no other rule reads it again. */
    private static final class Text {
        private final String original;
        private final StringBuilder plain;

        Text(String message) {
            String composed = Normalizer.normalize(message, Normalizer.Form.NFC).replaceAll("\\s+", " ").strip();
            String accentless = VietnameseParser.normalize(composed);
            original = composed.length() == accentless.length() ? composed : accentless;
            plain = new StringBuilder(accentless);
        }

        Matcher find(Pattern pattern) {
            return pattern.matcher(plain.toString());
        }

        void blank(int start, int end) {
            for (int i = start; i < end; i++) plain.setCharAt(i, ' ');
        }

        String original(int start, int end) {
            return original.substring(start, end);
        }

        /** The words between the two positions carry exactly these accents, or none at all. */
        boolean spells(int start, int end, String accented) {
            String typed = original(start, end).toLowerCase(Locale.ROOT);
            return typed.equals(accented) || typed.equals(VietnameseParser.normalize(accented));
        }
    }

    private ItineraryReader() {
    }

    public static ItineraryReading read(String message, LocalDate today) {
        var text = new Text(message);
        var include = new ArrayList<String>();
        var exclude = new ArrayList<String>();
        var interests = EnumSet.noneOf(Theme.class);
        var dislikes = EnumSet.noneOf(Theme.class);
        Boolean meals = take(text, NO_MEALS) ? Boolean.FALSE : take(text, MEALS) ? Boolean.TRUE : null;
        Pace pace = take(text, NOT_PACKED) || take(text, RELAXED) ? Pace.RELAXED : take(text, PACKED) ? Pace.PACKED : take(text, BALANCED) ? Pace.BALANCED : null;
        boolean shifted = take(text, SHIFT);
        Integer change = dayChange(text);
        names(text, EXCLUDE, exclude, dislikes);
        names(text, INCLUDE, include, interests);

        var dates = new Dates();
        dates.read(text, today);
        Integer days = days(text);
        // After the day count, because "3 ngày 2 đêm" also contains "ngày 2".
        boolean vague = (take(text, VAGUE_DATE) || shifted) && dates.start == null;
        if (dates.weekend && days != null) dates.end = null;
        var destinations = destinations(text);
        themes(text, interests, dislikes);
        interests.removeAll(dislikes);
        return new ItineraryReading(destinations, dates.start, dates.end, days, change, pace, interests, dislikes, include, exclude, meals,
                dates.unread || vague, complete(text));
    }

    private static final class Dates {
        LocalDate start;
        LocalDate end;
        boolean unread;
        boolean weekend;

        void read(Text text, LocalDate today) {
            var spans = new ArrayList<String>();
            for (var m = text.find(DATE); m.find(); ) {
                spans.add(m.group());
                text.blank(m.start(), m.end());
            }
            if (!spans.isEmpty()) {
                var stay = RelativeDateResolver.absolute(written(String.join(" den ", spans)), today);
                if (stay.isEmpty()) unread = true;
                else {
                    start = stay.get().checkIn();
                    end = stay.get().checkOut();
                }
            }
            for (var m = text.find(DAY_NAME); m.find(); ) {
                text.blank(m.start(), m.end());
                if (start != null) continue;
                named(m.group(), today);
                if (start == null) unread = true;
            }
        }

        private void named(String phrase, LocalDate today) {
            if (phrase.contains("hom nay")) start = today;
            else if (phrase.contains("mai")) start = today.plusDays(1);
            else if (phrase.contains("ngay kia")) start = today.plusDays(2);
            else if (phrase.contains("ngay nua")) {
                var count = Pattern.compile(COUNT + " ngay nua").matcher(phrase);
                if (count.find()) start = today.plusDays(VietnameseNumbers.integer(count.group(1)));
            } else if (phrase.contains("cuoi tuan")) {
                var relative = phrase.matches(".*cuoi tuan (?:sau|toi)") ? RelativeDateResolver.Relative.NEXT_WEEKEND : RelativeDateResolver.Relative.THIS_WEEKEND;
                RelativeDateResolver.relative(relative, null, today).ifPresent(stay -> {
                    start = stay.checkIn();
                    end = stay.checkOut();
                    weekend = true;
                });
            } else {
                boolean next = phrase.matches(".* (?:sau|toi)");
                String week = next && !phrase.contains("tuan") ? phrase.replaceAll(" (sau|toi)$", " tuan $1") : phrase;
                for (DayOfWeek day : DayOfWeek.values()) RelativeDateResolver.weekday(day, next, week, today).ifPresent(date -> start = date);
            }
        }

        /** The spellings the shared resolver does not read: "10 đến 12/1", "10-12 tháng 1", "10/1/27". */
        private static String written(String span) {
            String text = span.replaceAll("([0-9]{1,2}) thang ([0-9]{1,2})(?:(?: nam|,|/)? ?([0-9]{4}))?", "$1/$2/$3").replaceAll("/(?![0-9])", "");
            text = text.replaceAll("(?<![0-9/])([0-9]{1,2}/[0-9]{1,2})/([0-9]{2})(?![0-9])", "$1/20$2");
            text = text.replace('–', '-').replaceAll("(?:ngay|tu|vao|het) ", " ");
            return text.replaceAll("(?<![0-9/])([0-9]{1,2}) ?(?:-|den|toi) *([0-9]{1,2})(/[0-9]{1,2}(?:/[0-9]{4})?)", "$1$3 den $2$3");
        }
    }

    private static Integer dayChange(Text text) {
        var m = text.find(DAY_CHANGE);
        if (!m.find()) return null;
        text.blank(m.start(), m.end());
        int count = VietnameseNumbers.integer(m.group(2));
        return m.group(1).equals("them") ? count : -count;
    }

    private static Integer days(Text text) {
        var found = new LinkedHashSet<Integer>();
        for (var pattern : List.of(DAYS, SHORT_DAYS)) {
            for (var m = text.find(pattern); m.find(); ) {
                found.add(VietnameseNumbers.integer(m.group(1)));
                text.blank(m.start(), m.end());
            }
        }
        if (take(text, WEEK)) found.add(7);
        return found.size() == 1 ? found.iterator().next() : null;
    }

    private static void names(Text text, Pattern pattern, List<String> names, Set<Theme> themes) {
        for (var m = pattern.matcher(withoutFalseParticles(text)); m.find(); ) {
            String verb = text.plain.substring(m.start(), m.start(1)).strip().replaceAll("^(?:muon|nho|co) ", "").split(" ")[0];
            int at = text.plain.indexOf(verb, m.start());
            if (VERB_ACCENTS.containsKey(verb) && !text.spells(at, at + verb.length(), VERB_ACCENTS.get(verb))
                    && !(verb.equals("xoa") && text.spells(at, at + verb.length(), "xoá"))) continue;
            if (NOT_A_NAME.matcher(m.group(1)).matches()) continue;
            int from = m.start(1);
            for (var and = Pattern.compile(" va |$").matcher(m.group(1)); and.find(); from = m.start(1) + and.end()) {
                int to = m.start(1) + and.start();
                if (to <= from) continue;
                Theme theme = theme(text, from, to);
                if (theme != null) themes.add(theme);
                else names.add(text.original(from, to).strip());
            }
            text.blank(m.start(), m.end(1));
        }
    }

    /** Same positions as the text; a word that only looks like a closing particle without its accents no longer does. */
    private static String withoutFalseParticles(Text text) {
        var readable = new StringBuilder(text.plain);
        for (var m = text.find(PARTICLE); m.find(); ) {
            if (!text.spells(m.start(), m.end(), PARTICLES.get(m.group()))) readable.setCharAt(m.start(), 'z');
        }
        return readable.toString();
    }

    /** The phrase is nothing but a kind of place ("bảo tàng", "biển"), so it is a taste and not a name. */
    private static Theme theme(Text text, int start, int end) {
        String phrase = text.original(start, end).strip().toLowerCase(Locale.ROOT).replaceAll("^(?:các|những|nhiều) ", "");
        for (var entry : THEMES.entrySet()) {
            for (String word : entry.getValue().split("\\|")) {
                if (phrase.equals(word) || phrase.equals(VietnameseParser.normalize(word)) && word.contains(" ")) return entry.getKey();
            }
        }
        return null;
    }

    private static void themes(Text text, Set<Theme> interests, Set<Theme> dislikes) {
        boolean accentless = text.original.toLowerCase(Locale.ROOT).contentEquals(VietnameseParser.normalize(text.original));
        for (var entry : THEMES.entrySet()) {
            for (String word : entry.getValue().split("\\|")) {
                for (var m = text.find(word(Pattern.quote(VietnameseParser.normalize(word)))); m.find(); ) {
                    boolean exact = text.original(m.start(), m.end()).toLowerCase(Locale.ROOT).equals(word);
                    boolean taste = text.plain.substring(0, m.start()).matches(".*(?:thich|me|uu tien|quan tam|muon di|muon xem)[a-z ,]*");
                    if (!exact && !(accentless && (word.contains(" ") || taste))) continue;
                    boolean disliked = DISLIKE.matcher(text.plain.substring(0, m.start())).find();
                    (disliked ? dislikes : interests).add(entry.getKey());
                    text.blank(m.start(), m.end());
                }
            }
        }
    }

    private static List<String> destinations(Text text) {
        var found = new LinkedHashSet<String>();
        var departures = new LinkedHashSet<String>();
        for (City city : CITY_WORDS) {
            for (var m = text.find(city.pattern()); m.find(); ) {
                if (!text.spells(m.start(), m.end(), city.written())) continue;
                boolean departure = DEPARTURE.matcher(text.original(0, m.start()).toLowerCase(Locale.ROOT)).find();
                (departure ? departures : found).add(city.name());
                text.blank(m.start(), m.end());
            }
        }
        if (found.isEmpty() && departures.isEmpty()) {
            var masked = new StringBuilder(text.original);
            for (int i = 0; i < masked.length(); i++) if (text.plain.charAt(i) == ' ') masked.setCharAt(i, ' ');
            var m = PROPER.matcher(masked);
            if (m.find()) {
                found.add(m.group(1));
                text.blank(m.start(1), m.end(1));
            }
        }
        return List.copyOf(found.isEmpty() ? departures : found);
    }

    private static boolean complete(Text text) {
        return Arrays.stream(text.plain.toString().split("[\\s.,!?;:()\"“”]+")).allMatch(word -> word.isEmpty() || FILLERS.contains(word));
    }

    private static boolean take(Text text, Pattern pattern) {
        boolean found = false;
        for (var m = text.find(pattern); m.find(); found = true) text.blank(m.start(), m.end());
        return found;
    }

    /** The canonical name of a city written in one of its usual ways, or the text itself. */
    public static String canonicalCity(String name) {
        String plain = plainCity(name);
        return CITY_WORDS.stream().filter(city -> plainCity(city.written()).equals(plain)).map(City::name).findFirst().orElse(name.strip());
    }

    public static String plainCity(String name) {
        return VietnameseParser.normalize(name).replaceFirst("^(?:tp\\.? |thanh pho |tinh )", "");
    }


    private static Pattern word(String expression) {
        return Pattern.compile("(?<![a-z0-9])(?:" + expression + ")(?![a-z0-9])");
    }

    private static List<City> cities() {
        var all = new ArrayList<City>();
        for (String city : CITIES) all.add(city(city.toLowerCase(Locale.ROOT), city));
        ALIASES.forEach((written, name) -> all.add(city(written, name)));
        all.sort((a, b) -> b.written().length() - a.written().length());
        return List.copyOf(all);
    }

    private static City city(String written, String name) {
        return new City(written, name, word("(?:tp\\.? |thanh pho )?" + Pattern.quote(VietnameseParser.normalize(written))));
    }

    private static Map<Theme, String> themes() {
        var words = new EnumMap<Theme, String>(Theme.class);
        words.put(Theme.MUSEUM, "bảo tàng|triển lãm");
        words.put(Theme.HISTORICAL, "di tích lịch sử|di tích|lịch sử|cố đô|phố cổ|lăng tẩm|văn hóa lịch sử");
        words.put(Theme.RELIGIOUS, "chùa chiền|đền chùa|nhà thờ|tâm linh|chùa|đền");
        words.put(Theme.BEACH, "bãi biển|tắm biển|biển|đảo");
        words.put(Theme.NATURE, "thiên nhiên|thác nước|rừng núi|rừng|núi|suối|thác|hang động|cảnh đẹp");
        words.put(Theme.VIEWPOINT, "ngắm cảnh|săn mây|ngắm hoàng hôn|ngắm bình minh|view đẹp");
        words.put(Theme.PARK, "công viên|vườn hoa");
        words.put(Theme.LANDMARK, "kiến trúc|biểu tượng|công trình nổi tiếng");
        words.put(Theme.MARKET, "chợ đêm|mua sắm|chợ");
        words.put(Theme.ENTERTAINMENT, "khu vui chơi|vui chơi|giải trí");
        return words;
    }
}
