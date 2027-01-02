package app.okur.engine.places

/**
 * Countries and well known towns, in Turkish and English. A word that only ever begins a sentence is looked up only when it is one of these:
 * every ordinary word has a capital there, and ordinary words of a book are nobody's business. Names that are also common words are left out.
 */
internal object KnownPlaces {
    private val names = ("Türkiye Turkey Yunanistan Greece Bulgaristan Bulgaria Romanya Romania Sırbistan Serbia Hırvatistan Croatia Bosna Bosnia Arnavutluk Albania Makedonya Macedonia Macaristan Hungary Avusturya Austria " +
        "Almanya Germany Fransa France İtalya Italy İspanya Spain Portekiz Portugal İngiltere England İskoçya Scotland İrlanda Ireland Britanya Britain Hollanda Netherlands Belçika Belgium İsviçre Switzerland Danimarka Denmark Norveç Norway " +
        "İsveç Sweden Finlandiya Finland İzlanda Iceland Polonya Poland Çekya Slovakya Slovakia Slovenya Slovenia Ukrayna Ukraine Rusya Russia Belarus Litvanya Lithuania Letonya Latvia Estonya Estonia Gürcistan Georgia Ermenistan Armenia " +
        "Azerbaycan Azerbaijan İran Iran Irak Iraq Suriye Syria Lübnan Lebanon İsrail Israel Filistin Palestine Ürdün Jordan Mısır Egypt Libya Tunus Tunisia Cezayir Algeria Fas Morocco Sudan Etiyopya Ethiopia Kenya Tanzanya Tanzania Nijerya Nigeria " +
        "Gana Ghana Senegal Angola Mozambik Mozambique Madagaskar Madagascar Arabistan Arabia Yemen Umman Oman Kuveyt Kuwait Katar Qatar Afganistan Afghanistan Pakistan Hindistan India Nepal Bangladeş Bangladesh Tayland Thailand Vietnam " +
        "Kamboçya Cambodia Laos Myanmar Malezya Malaysia Singapur Singapore Endonezya Indonesia Filipinler Philippines Çin China Japonya Japan Kore Korea Tayvan Taiwan Moğolistan Mongolia Kazakistan Kazakhstan Özbekistan Uzbekistan Avustralya Australia " +
        "Kanada Canada Amerika America Meksika Mexico Küba Cuba Jamaika Jamaica Guatemala Honduras Nikaragua Nicaragua Panama Kolombiya Colombia Venezuela Ekvador Ecuador Peru Bolivya Bolivia Brezilya Brazil Paraguay Uruguay Arjantin Argentina Şili Chile " +
        "Avrupa Europe Asya Asia Afrika Africa Anadolu Anatolia Trakya Thrace Balkanlar Balkans Sibirya Siberia Bavyera Bavaria Normandiya Normandy Provence Toskana Tuscany Sicilya Sicily Sardinya Sardinia Girit Crete Kıbrıs Cyprus Rodos Rhodes Malta Korsika Corsica " +
        "İstanbul Ankara İzmir Bursa Antalya Adana Konya Gaziantep Kayseri Eskişehir Diyarbakır Trabzon Samsun Erzurum Malatya Sivas Edirne Çanakkale Mersin Hatay Antakya Mardin Şanlıurfa Kars Rize Bodrum Marmaris Fethiye Kapadokya Cappadocia Pamukkale " +
        "Kadıköy Üsküdar Beşiktaş Beyoğlu Galata Karaköy Eminönü Sultanahmet Fatih Balat Fener Eyüpsultan Şişli Nişantaşı Taksim Cihangir Ortaköy Bebek Sarıyer Moda Kuzguncuk Çengelköy Bakırköy Yeşilköy Heybeliada Büyükada Haliç " +
        "Aksaray Beyazıt Laleli Cibali Kandilli Tophane Kasımpaşa Samatya Yedikule Edirnekapı Topkapı Ayvansaray Unkapanı Tahtakale Süleymaniye Ayasofya Kumkapı Yenikapı Cağaloğlu Sirkeci Hasköy Eyüp Kâğıthane Beykoz Kanlıca Beylerbeyi Anadoluhisarı Rumelihisarı " +
        "Rumeli Kocaeli Tunceli Kırklareli Denizli Bolu Gelibolu Safranbolu İnebolu Tirebolu Niğbolu Amasya Manisa Kütahya Tokat Van Budin Buda Eflak Boğdan Erdel Kırım Mora Halep Basra Musul Tebriz Revan " +
        "Londra London Paris Berlin Roma Rome Madrid Barselona Barcelona Lizbon Lisbon Porto Viyana Vienna Prag Prague Budapeşte Budapest Varşova Warsaw Krakov Krakow Amsterdam Rotterdam Brüksel Brussels Anvers Antwerp Cenevre Geneva Zürih Zurich Basel " +
        "Münih Munich Hamburg Frankfurt Köln Cologne Bonn Dresden Leipzig Stuttgart Milano Milan Venedik Venice Floransa Florence Napoli Naples Torino Turin Bologna Cenova Genoa Palermo Marsilya Marseille Lyon Bordeaux Strasbourg Toulouse Sevilla Seville " +
        "Granada Valencia Toledo Atina Athens Selanik Thessaloniki Sofya Sofia Bükreş Bucharest Belgrad Belgrade Zagreb Saraybosna Sarajevo Üsküp Skopje Tiran Tirana Moskova Moscow Petersburg Leningrad Kiev Kyiv Odessa Tiflis Tbilisi Erivan Yerevan Bakü Baku " +
        "Kopenhag Copenhagen Stockholm Oslo Helsinki Reykjavik Dublin Edinburgh Glasgow Manchester Liverpool Birmingham Oxford Cambridge Tahran Tehran Bağdat Baghdad Şam Damascus Halep Aleppo Beyrut Beirut Kudüs Jerusalem Amman Kahire Cairo İskenderiye Alexandria " +
        "Mekke Mecca Medine Medina Riyad Riyadh Dubai Kazablanka Casablanca Marakeş Marrakesh Tanca Tangier Nairobi Lagos Johannesburg Delhi Mumbai Bombay Kalküta Calcutta Karaçi Karachi Kabil Kabul Taşkent Tashkent Semerkant Samarkand Buhara Bukhara " +
        "Pekin Beijing Şanghay Shanghai Hongkong Seul Seoul Bangkok Hanoi Saygon Saigon Manila Cakarta Jakarta Tokyo Kyoto Osaka Kobe Nara Yokohama Nagoya Sapporo Hiroşima Hiroshima Nagasaki Fukuoka Hokkaido Sydney Melbourne " +
        "Washington Boston Chicago Philadelphia Detroit Miami Atlanta Dallas Houston Denver Seattle Toronto Montreal Vancouver Kaliforniya California Teksas Texas Florida Alaska Hawaii Manhattan Brooklyn Havana Bogota Lima Santiago Caracas").split(' ').map(PlaceNames::key).toHashSet()

    fun has(name: String) = PlaceNames.key(name) in names
}
