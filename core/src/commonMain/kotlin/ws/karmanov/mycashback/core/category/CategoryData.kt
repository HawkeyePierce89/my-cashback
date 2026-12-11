package ws.karmanov.mycashback.core.category

/** A category whose aliases are its [displayName] followed by [aliases]. */
private fun category(id: String, displayName: String, vararg aliases: String) =
    Category(id, displayName, listOf(displayName) + aliases)

/**
 * The dictionary data behind [CategoryDictionary.categories]. Any change here must bump
 * [CategoryDictionary.VERSION].
 *
 * Merges and separations follow how Russian banks name their categories: "Рестораны", "Кафе" and
 * "Кафе и рестораны" are one category, while fast food, pharmacies, car services, car parts,
 * hotels, air tickets, railway tickets and taxi stay separate. Short generic names join the category
 * they name ("Спорт", "Дети", "Здоровье", "Транспорт"), while the broad "Авто", "Красота" and
 * "Электроника и бытовая техника" are categories of their own, apart from their narrower neighbours.
 */
internal val CATEGORY_DATA: List<Category> = listOf(
    category(
        CategoryDictionary.BASE_RATE_ID, "Всё остальное",
        "Все покупки", "На всё", "На все покупки", "Остальные покупки", "Все остальные покупки", "Прочие покупки", "Любые покупки",
    ),
    category("supermarkets", "Супермаркеты", "Продукты", "Продуктовые магазины", "Продуктовые супермаркеты", "Продукты питания"),
    category("restaurants", "Кафе и рестораны", "Рестораны", "Рестораны и кафе", "Кафе", "Кафе, бары, рестораны"),
    category("fast_food", "Фастфуд", "Фаст-фуд", "Фаст фуд"),
    category("coffee_shops", "Кофейни"),
    category("food_delivery", "Доставка еды"),
    category("pharmacies", "Аптеки", "Аптека"),
    category(
        "medicine", "Медицина",
        "Медицинские услуги", "Медицинские клиники", "Здоровье и медицина", "Медицина и здоровье", "Медицинские центры", "Клиники", "Здоровье",
    ),
    category("dentistry", "Стоматология"),
    category("optics", "Оптика"),
    category("clothes", "Одежда и обувь", "Магазины одежды", "Одежда"),
    category("shoes", "Обувь"),
    category("accessories", "Аксессуары"),
    category("jewelry", "Ювелирные изделия", "Ювелирные украшения", "Ювелирные магазины"),
    category("cosmetics", "Косметика и парфюмерия", "Косметика", "Парфюмерия"),
    category("beauty", "Салоны красоты", "Парикмахерские"),
    category("beauty_general", "Красота"),
    category(
        "telecom", "Связь, интернет и ТВ",
        "Связь", "Мобильная связь", "Сотовая связь", "Интернет и ТВ", "Связь и интернет", "Связь, интернет и телевидение",
        "Интернет и телевидение", "ТВ",
    ),
    category("utilities", "ЖКХ", "ЖКУ", "Коммунальные услуги", "Коммунальные платежи"),
    category("fuel", "АЗС", "Топливо", "Заправки", "Автозаправки", "Топливо и АЗС", "АЗС и топливо"),
    category("auto", "Авто", "Автомобиль"),
    category("car_services", "Автоуслуги", "Автосервис", "Автосервисы"),
    category("car_parts", "Автозапчасти", "Запчасти", "Автозапчасти и автотовары"),
    category("car_wash", "Автомойки", "Автомойка"),
    category("parking", "Парковки", "Парковка"),
    category("toll_roads", "Платные дороги"),
    category("car_rental", "Аренда авто", "Аренда автомобилей", "Прокат автомобилей"),
    category("carsharing", "Каршеринг"),
    category("kicksharing", "Самокаты", "Кикшеринг", "Аренда самокатов", "Электросамокаты"),
    category("taxi", "Такси"),
    category("public_transport", "Общественный транспорт", "Городской транспорт", "Метро", "Транспорт"),
    category("air_tickets", "Авиабилеты", "Авиакомпании"),
    category("railway_tickets", "Ж/д билеты", "ЖД билеты", "Железнодорожные билеты", "ЖД", "Ж/д", "Ж/Д"),
    category("bus_tickets", "Автобусные билеты", "Междугородние автобусы"),
    category("hotels", "Отели", "Гостиницы", "Отели и гостиницы"),
    category("travel", "Путешествия", "Туризм"),
    category("tour_agencies", "Турагентства", "Туроператоры", "Турагентства и туроператоры"),
    category("duty_free", "Duty Free", "Дьюти фри"),
    category("cinema", "Кино", "Кинотеатры"),
    category("online_cinema", "Онлайн-кинотеатры"),
    category("entertainment", "Развлечения", "Развлечения и досуг"),
    category("theatres", "Театры", "Театр"),
    category("concerts", "Концерты"),
    category("museums", "Музеи", "Музеи и выставки"),
    category("art", "Искусство"),
    category("books", "Книги", "Книжные магазины"),
    category("stationery", "Канцтовары", "Канцелярия", "Канцелярские товары"),
    category("music", "Музыка"),
    category("games", "Игры", "Видеоигры", "Компьютерные игры"),
    category("digital_goods", "Цифровые товары"),
    category("sport_goods", "Спорттовары", "Спортивные товары", "Товары для спорта", "Спорт"),
    category("fitness", "Фитнес", "Фитнес-клубы"),
    category("electronics", "Электроника", "Цифровая техника", "Электроника и техника"),
    category("home_appliances", "Бытовая техника"),
    category("electronics_appliances", "Электроника и бытовая техника"),
    category("home_repair", "Дом и ремонт", "Строительство и ремонт", "Товары для ремонта", "Стройматериалы"),
    category("home_goods", "Товары для дома", "Всё для дома"),
    category("furniture", "Мебель"),
    category("garden", "Дача и сад", "Сад и огород", "Товары для сада"),
    category("pets", "Животные", "Зоотовары", "Товары для животных", "Зоомагазины"),
    category("veterinary", "Ветеринария", "Ветклиники", "Ветеринарные клиники"),
    category("kids", "Детские товары", "Товары для детей", "Для детей", "Дети"),
    category("toys", "Игрушки"),
    category("flowers", "Цветы"),
    category("souvenirs", "Сувениры", "Подарки и сувениры", "Сувениры и подарки"),
    category("education", "Образование", "Обучение", "Образовательные услуги"),
    category("marketplaces", "Маркетплейсы"),
    category("household_chemicals", "Бытовая химия"),
    category("photo_video", "Фото и видео"),
    category("hobby", "Хобби", "Хобби и творчество", "Товары для хобби"),
    category("dry_cleaning", "Химчистка", "Химчистки"),
    category("charity", "Благотворительность"),
)
