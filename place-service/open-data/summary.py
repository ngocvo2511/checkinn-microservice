"""Vietnamese one-line summaries of dining places, built only from OSM tags."""
import re
SERVES = {k: label for label, keys in {
    'món Việt': 'vietnamese', 'hải sản': 'seafood hải_sản fish', 'món Á': 'asian oriental', 'món địa phương': 'regional local', 'pizza': 'pizza italian_pizza',
    'trà sữa': 'bubble_tea trà_sữa milktea', 'trà': 'tea tea_shop teahouse', 'món Nhật': 'japanese', 'sushi': 'sushi', 'ramen': 'ramen', 'bữa sáng': 'breakfast',
    'món nước': 'noodle noodles beef_noodle', 'phở': 'phở pho', 'món Hàn': 'korean hàn_quốc', 'món Hoa': 'chinese cantonese', 'món Đài Loan': 'taiwanese',
    'món quốc tế': 'international', 'kem': 'ice_cream', 'burger': 'burger', 'sandwich': 'sandwich', 'bánh mì': 'banh_mi', 'gà': 'chicken', 'đồ nướng': 'barbecue bbq grill nướng thịt_nướng',
    'món Ý': 'italian', 'mì Ý': 'pasta', 'món Ấn': 'indian', 'cà ri': 'curry', 'bánh ngọt': 'cake pastry', 'món Thái': 'thai', 'món Mỹ': 'american', 'bít tết': 'steak_house steak',
    'lẩu': 'hotpot hot_pot lẩu', 'món Pháp': 'french', 'món Mexico': 'mexican', 'món Nga': 'russian', 'món tráng miệng': 'dessert', 'nước ép': 'juice', 'sinh tố': 'smoothie smoothies',
    'món Âu': 'western european', 'món Địa Trung Hải': 'mediterranean', 'buffet': 'buffet', 'món Đức': 'german', 'kebab': 'kebab', 'món Thổ Nhĩ Kỳ': 'turkish', 'đồ ăn nhanh': 'fast_food',
    'salad': 'salad', 'cơm': 'rice cơm', 'món Tây Ban Nha': 'spanish tapas', 'cà phê': 'coffee_shop coffee cafe',
}.items() for k in keys.split()}
# Too broad to say anything about a cafe: OSM tags coffee chains as `vietnamese`.
NOT_FOR_CAFES = {'cà phê', 'món Việt', 'món Á', 'món địa phương', 'món quốc tế'}
LANE = re.compile(r'(ngõ|ngách|hẻm|kiệt)\b', re.I)
NAMED = re.compile(r'(đường|phố|đại lộ|quốc lộ|tỉnh lộ|ql|tl|hương lộ|ấp|thôn|xóm|khu|bến)\b', re.I)

def road(street):
    s = re.sub(r'\s+', ' ', street or '').strip()
    if s.islower() or s.isupper() and not re.search(r'\d', s): s = s.title()
    if re.fullmatch(r'\d{1,2}/\d{1,2}', s): return f'trên đường {s}' if s in ('30/4', '3/2', '2/9', '26/3', '19/5', '1/5') else None
    if not 3 <= len(s) <= 40 or re.search(r'[,;:]|[^\W\d_a-zA-ZÀ-ỹĐđ]', s): return None
    if re.match(r'\d', s) and not re.match(r'\d{1,2} th[áa]ng \d{1,2}$', s, re.I): return None
    if LANE.match(s): return f'trong {s[0].lower()}{s[1:]}'
    if re.match(r'(ấp|thôn|xóm|khu)\b', s, re.I): return f'tại {s[0].lower()}{s[1:]}'
    if m := re.match(r'(đường|phố|đại lộ)\b', s, re.I): return f'trên {m[0].lower()}{s[m.end():]}'
    if NAMED.match(s) or re.search(r'\b(street|road|st|rd)\b\.?', s, re.I): return f'trên {s}'
    return f'trên đường {s}'

def hours(value):
    if value == '24/7': return 'Mở cửa 24/7.'
    m = re.fullmatch(r'(?:Mo-Su )?(\d\d:\d\d)-(\d\d:\d\d)', value)
    return f'Mở cửa {m[1]}–{m[2]} hằng ngày.' if m else None

def dining_summary(p, street):
    """Returns None when OSM records no street, cuisine or opening hours."""
    known = p['hours_source'] == 'OSM'
    if not (street or p.get('cuisine') or known): return None
    cafe = p['category'] == 'CAFE'
    tags = [x.strip().lower().replace(' ', '_') for x in re.split('[;,]', p.get('cuisine') or '')]
    serves = [x for x in dict.fromkeys(SERVES.get(t) for t in tags) if x and not (cafe and x in NOT_FOR_CAFES)][:3]
    at = road(street); place = f"{at}, {p['province']}" if at else f"tại {p['province']}"
    parts = [f"{'Quán cà phê' if cafe else 'Quán ăn'} {place}."]
    if serves: parts.append('Phục vụ ' + (', '.join(serves[:-1]) + ' và ' + serves[-1] if len(serves) > 1 else serves[0]) + '.')
    if known and (h := hours(p['opening_hours'])): parts.append(h)
    return ' '.join(parts)
