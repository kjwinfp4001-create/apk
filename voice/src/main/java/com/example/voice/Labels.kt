package com.example.voice

/** ML Kit 물체 이름(영어) → 한국어 */
object Labels {
    private val KO = mapOf(
        "Person" to "사람", "Smile" to "웃는 얼굴", "Hand" to "손", "Beard" to "수염", "Hair" to "머리카락",
        "Eyelash" to "속눈썹", "Selfie" to "셀카", "Baby" to "아기", "Crowd" to "사람들", "Team" to "팀",
        "Cat" to "고양이", "Dog" to "강아지", "Bird" to "새", "Fish" to "물고기", "Horse" to "말", "Insect" to "곤충",
        "Butterfly" to "나비", "Bear" to "곰", "Cattle" to "소", "Pet" to "반려동물", "Duck" to "오리", "Rabbit" to "토끼",
        "Food" to "음식", "Fruit" to "과일", "Vegetable" to "채소", "Bread" to "빵", "Cake" to "케이크", "Cookie" to "쿠키",
        "Pizza" to "피자", "Hot dog" to "핫도그", "Cheeseburger" to "치즈버거", "Sushi" to "초밥", "Noodle" to "국수",
        "Pasta" to "파스타", "Candy" to "사탕", "Chocolate" to "초콜릿", "Coffee" to "커피", "Tea" to "차", "Juice" to "주스",
        "Wine" to "와인", "Beer" to "맥주", "Egg" to "달걀", "Rice" to "밥", "Bento" to "도시락", "Soup" to "국",
        "Cup" to "컵", "Mug" to "머그잔", "Bottle" to "병", "Plate" to "접시", "Bowl" to "그릇", "Fork" to "포크",
        "Spoon" to "숟가락", "Chopsticks" to "젓가락", "Tableware" to "식기", "Kitchen" to "부엌", "Sink" to "싱크대",
        "Mobile phone" to "휴대폰", "Computer" to "컴퓨터", "Laptop" to "노트북", "Keyboard" to "키보드", "Mouse" to "마우스",
        "Monitor" to "모니터", "Television" to "텔레비전", "Screen" to "화면", "Camera" to "카메라", "Headphones" to "헤드폰",
        "Musical instrument" to "악기", "Guitar" to "기타", "Piano" to "피아노", "Drum" to "드럼", "Microphone" to "마이크",
        "Chair" to "의자", "Table" to "탁자", "Desk" to "책상", "Couch" to "소파", "Bed" to "침대", "Shelf" to "선반",
        "Cabinetry" to "수납장", "Curtain" to "커튼", "Lamp" to "전등", "Clock" to "시계", "Watch" to "손목시계",
        "Door" to "문", "Window" to "창문", "Stairs" to "계단", "Room" to "방", "Bathroom" to "욕실", "Toilet" to "변기",
        "Book" to "책", "Paper" to "종이", "Pen" to "펜", "Pencil" to "연필", "Newspaper" to "신문", "Poster" to "포스터",
        "Comics" to "만화", "Bag" to "가방", "Backpack" to "배낭", "Handbag" to "핸드백", "Umbrella" to "우산",
        "Glasses" to "안경", "Sunglasses" to "선글라스", "Hat" to "모자", "Cap" to "모자", "Shoe" to "신발", "Sneakers" to "운동화",
        "Jeans" to "청바지", "Shirt" to "셔츠", "Jacket" to "재킷", "Dress" to "원피스", "Shorts" to "반바지", "Sock" to "양말",
        "Tie" to "넥타이", "Scarf" to "목도리", "Ring" to "반지", "Necklace" to "목걸이", "Jewellery" to "장신구",
        "Toy" to "장난감", "Doll" to "인형", "Teddy bear" to "곰인형", "Balloon" to "풍선", "Ball" to "공", "Game" to "게임",
        "Car" to "자동차", "Bus" to "버스", "Bicycle" to "자전거", "Motorcycle" to "오토바이", "Train" to "기차",
        "Airplane" to "비행기", "Boat" to "배", "Truck" to "트럭", "Wheel" to "바퀴", "Tire" to "타이어", "Vehicle" to "탈것",
        "Building" to "건물", "House" to "집", "Bridge" to "다리", "Road" to "길", "Tower" to "탑", "Skyscraper" to "고층 건물",
        "Sky" to "하늘", "Cloud" to "구름", "Sunset" to "노을", "Moon" to "달", "Star" to "별", "Rainbow" to "무지개",
        "Tree" to "나무", "Plant" to "식물", "Flower" to "꽃", "Grass" to "풀", "Leaf" to "잎", "Forest" to "숲",
        "Mountain" to "산", "Beach" to "해변", "Sea" to "바다", "Lake" to "호수", "River" to "강", "Waterfall" to "폭포",
        "Snow" to "눈", "Ice" to "얼음", "Fire" to "불", "Bonfire" to "모닥불", "Garden" to "정원", "Park" to "공원",
        "Pattern" to "무늬", "Text" to "글자", "Handwriting" to "손글씨", "Font" to "글꼴", "Logo" to "로고",
        "Flag" to "깃발", "Statue" to "조각상", "Painting" to "그림", "Art" to "미술", "Sculpture" to "조각",
        "Money" to "돈", "Coin" to "동전", "Box" to "상자", "Basket" to "바구니", "Candle" to "초", "Gift" to "선물",
        "Christmas" to "크리스마스", "Party" to "파티", "Sports" to "운동", "Swimming" to "수영", "Dance" to "춤",
        "Sitting" to "앉아 있음", "Standing" to "서 있음", "Running" to "달리기", "Skateboard" to "스케이트보드"
    )

    fun ko(en: String): String = KO[en] ?: en
}
