package com.aegisvault.app.vault

import java.security.SecureRandom

/**
 * Suggests passphrases made of random everyday words. The list was written for AegisVault. It is not
 * secret: the strength comes only from the random choice.
 */
object PassphraseWords {
  const val WORD_COUNT = 5

  private val random = SecureRandom()

  /** Picks each word on its own, so every word of the list is equally likely every time. */
  fun suggest(): String = List(WORD_COUNT) { WORDS[random.nextInt(WORDS.size)] }.joinToString(" ")

  internal val WORDS: List<String> = """
    acorn actor adobe agent alarm album alley almond alpine amber anchor angle ankle antler apple apricot apron
    arcade archer arctic arena armor arrow artist aspen atlas atom attic august aunt autumn avenue avocado
    awning bacon badge badger bagel baker balcony ballet balloon bamboo banana banjo banner barber barley barn
    barrel basil basin basket battery beach beacon beaver bedroom beetle bell bench berry bicycle biscuit bishop
    bison blanket blazer blender blossom blouse bobcat bonfire bonnet bookcase boots border bottle boulder
    bouquet bowling bracelet bramble branch brass bread breeze brick bridge bronze broom brother bubble bucket
    buffalo bugle builder bumper bungalow burger butler butter button cabbage cabin cable cactus calendar camel
    camera campfire canal canary candle candy cannon canoe canvas canyon captain caramel caravan cardinal
    carnival carpet carrot cashew castle catalog cavern cedar celery cello cement cereal chalk channel chapel
    chariot cheese cherry chess chestnut chicken chimney china chisel chocolate cider cinema circle circus
    citrus clarinet clay cliff clinic clock closet cloud clover cobalt cobbler cobra cockpit cocoa coconut
    coffee collar comet compass concert cookie copper coral corner cottage cotton couch cougar counter cousin
    cowboy coyote cradle crane crater crayon cream creek cricket crocus crown crumb crystal cupboard curtain
    cushion cyclone cymbal dagger daisy dancer dawn deacon december deer dentist desert desk diamond diary
    dinner diver doctor dolphin domino donkey donut door dragonfly drawer dresser driver drum duck dune dusk
    dustpan eagle earring easel eastern echo eclipse editor eggplant elbow elder elephant elevator ember emerald
    engine envelope epoch equator eraser evening exhibit fabric falcon family farmer feather fence fennel fern
    ferry festival fiddle field figure finch finger fire firefly flag flame flannel flask flute foam folder
    forest fork fossil fountain freckle freezer freight friend frog frost fruit funnel furnace gadget galaxy
    gallery garage garden garlic garnet gate gazelle gecko geyser ginger giraffe glacier glass globe glove goat
    goggles golden goose gopher granite grape grass gravel gravy green grill grocer guitar gully gust hallway
    hammer hammock hamster handle harbor harness harp harvest hatchet hawk hazel headlight heather hedge helmet
    heron hickory highway hiker hillside hinge hockey holiday hollow honey hood hoof horizon hornet horse hotel
    hummus hunter hurdle iceberg icicle igloo iguana indigo inkwell insect island ivory jacket jaguar january
    jasmine jelly jersey jewel jigsaw jockey journal juice july jumper june jungle juniper jury kangaroo kayak
    kennel kernel kettle keyboard kidney kitchen kite kitten kiwi knee knight knuckle koala label lace ladder
    ladle lagoon lake lamp lantern larch lasso laundry lava lavender lawn leaf leather lemon lentil leopard
    letter lettuce library lighthouse lilac lily lime linen lion lizard llama lobster locker locket locust lodge
    lotus lumber lunch lynx machine magnet magnolia magpie mailbox mallet mammoth mandolin mango manor mantle
    maple marble march margin marina market marmot marsh mask mason meadow medal melody melon memo merchant
    mercury meteor metro midnight milk mill mineral minnow mint mirror mitten mocha molar monday monkey monsoon
    moon moose mortar mosaic mosque moss motel moth motor mountain mouse movie muffin mulberry muscle museum
    mushroom music mustard myrtle napkin narwhal navy nebula necklace nectar needle nephew nest nickel nightfall
    noodle north notebook november nugget nurse nutmeg oasis oatmeal oboe ocean october octopus office olive
    omelet onion opal opera orange orbit orchard orchid oregano organ osprey ostrich otter outpost oven overcoat
    oxygen oyster pacific package paddle padlock painter palace palm pancake panda panel panther papaya paper
    parade parcel park parrot parsley partner passport pasta pastry patio pavement peach peacock peanut pear
    pearl pebble pecan pedal pelican pencil penguin pepper perfume petal piano pickle picnic pigeon pillow pilot
    pine pioneer pipe pirate pistachio pitcher pizza planet plank plaster plate plaza plum plumber pocket poem
    poet polar pollen pond pony popcorn poplar poppy porch porcupine portrait postcard potato pottery powder
    prairie present printer prism pudding puddle puffin pulley pumpkin puppet puppy purple puzzle pyramid python
    quail quarry quartz queen quill quilt quiver rabbit raccoon radar radio radish raft railway rainbow raincoat
    raisin ranch ranger raspberry raven ravine razor recipe record reef reindeer ribbon rice ridge river
    roadside robin robot rocket rooftop rooster rope rosemary rowboat ruby rudder ruler runway russet saddle
    saffron sailor salad salmon salsa sandal sandwich sapphire satchel saturn sauce saucer sausage savanna
    sawdust saxophone scarf school scissors scooter scout scroll sculptor seagull seahorse seaside season
    seaweed secret seed september shadow shark sheep shelf shell shepherd sheriff shield ship shirt shore shovel
    shower shrimp shuttle silk silver sister skate skeleton sketch skillet skirt skyline sled sleet slipper
    slope sloth smoke snail sneaker snow soap soccer socket sofa soldier sonnet soup southern spade spaniel
    sparrow spatula spice spider spinach spiral spoon spring sprout spruce square squash squid squirrel stable
    stadium stairs stamp starfish statue steam steel stencil steward stone stool stork storm stove strawberry
    stream street string studio submarine suburb subway sugar suitcase summer summit sunday sundial sunflower
    sunrise surfboard swallow swamp swan sweater sweeper swimmer sycamore syrup table tablet tadpole tailor
    talon tambourine tango tapestry tavern taxi teacher teacup teapot telescope temple tennis terrace theater
    thicket thimble thistle thread throne thunder thursday thyme ticket tiger timber toast toaster tomato torch
    tornado tortoise toucan towel tower tractor trailer train transit trapeze treasure tree trellis triangle
    tricycle trolley trombone trophy trout trowel truck truffle trumpet trunk tuba tugboat tulip tumbler tuna
    tundra tunnel turban turbine turkey turnip turquoise turtle tuxedo twig typhoon umbrella uncle unicorn
    uniform upstairs urchin utensil vacuum valley valve vanilla vase vault velvet vendor veranda vessel vest
    village vine vinegar violet violin viper visitor volcano volleyball voyage vulture waffle wagon waiter
    wallet walnut walrus warbler wardrobe washer wasp water waterfall wave weasel weather weaver wednesday
    weekend western whale wheat wheel whisker whistle widow willow window winter wisdom wizard wolf wombat
    woodland workshop wreath wren wrench yacht yard yarn yellow yogurt yonder zebra zeppelin zigzag zinc zipper
    zither zucchini
  """.trim().split(Regex("\\s+"))
}
