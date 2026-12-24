package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** The declarations of C and C++ files, without a language server. */
class COutlineTest {
    // Indented by the class it is in, with the letter of its kind: "C Cart", "  F total".
    private fun outline(code: String): List<String> = Outline.of(Rope.of(code), CTokenizer).map {
        assertEquals(it.name.removePrefix("~").substringBefore(' ').take(3), code.substring(it.offset).removePrefix("~").take(it.name.removePrefix("~").substringBefore(' ').length).take(3), "where the name is")
        "  ".repeat(it.depth) + it.kind.name[0] + " " + (it.owner?.let { owner -> "$owner::" } ?: "") + it.name
    }

    @Test
    fun aHeaderOfCpp() = assertEquals(
        listOf(
            "N shop", "  C Item", "    P name", "    P price", "    P count", "  E Unit", "  C Cart", "    F Cart", "    F Cart", "    F ~Cart",
            "    F add", "    F total", "    F operator==", "    F operator()", "    F operator bool", "    F make", "    C Line", "      P next", "    P items", "    P byName", "    P onChange",
            "    P kMax", "  C Box", "    F get", "    P value", "  C Items", "  F max",
        ),
        outline(
            """
            #pragma once
            #include <vector>
            #ifndef CART_H
            #define CART_H
            // class Commented {};
            namespace shop {
            class Forward;
            struct Item {
                std::string name;
                double price = 0.0, *count;
            };
            enum class Unit : int { Piece, Gram };
            class SHOP_API Cart final : public Base<Item>, private Other {
                Q_OBJECT
            public:
                explicit Cart(int size) : size_(size), items{size} { reset(); }
                Cart(const Cart&) = delete;
                virtual ~Cart();
                void add(Item item, int count = 1);
                [[nodiscard]] double total() const noexcept override { return sum({1, 2}); }
                bool operator==(const Cart& other) const = default;
                int operator()(int a) { return a; }
                operator bool() const;
                static std::unique_ptr<Cart> make();
                friend class Printer;
                struct Line { Line* next; };
            private:
                std::vector<Item> items;
                std::map<std::string, std::function<void(int)>> byName;
                void (*onChange)(Cart&);
                static constexpr int kMax{100};
            };
            template <typename T, int N = (3 > 2)>
            class Box {
                T get() const { if (value) { return *value; } return {}; }
                T* value;
            };
            using Items = std::vector<Item>;
            using namespace std;
            template <class T> T max(T a, T b) { return a < b ? b : a; }
            } // namespace shop
            #endif
            """.trimIndent(),
        ),
    )

    @Test
    fun aSourceOfCppKnowsTheClassOfItsFunctions() {
        val code = """
            #include "cart.h"
            namespace {
            int counter = 0;
            }
            namespace shop::detail {
            Cart::Cart(int size)
                : size_(size), items{size}
            {
            }
            Cart::~Cart() = default;
            double Cart::total() const { return 0; }
            template <typename T>
            T Box<T>::get() const { return *value; }
            std::ostream& operator<<(std::ostream& out, const Cart& cart) { return out; }
            }
            TEST(CartTest, IsEmpty) { EXPECT_TRUE(Cart(1).empty()); }
            auto twice = [](int x) { return 2 * x; };
            int main() { int local = 1; }
        """.trimIndent()
        assertEquals(
            listOf("P counter", "N detail", "  F Cart::Cart", "  F Cart::~Cart", "  F Cart::total", "  F Box::get", "  F operator<<", "P twice", "F main"),
            outline(code),
        )
        val file = FileIndex.File("/p/cart.cpp", "cart.cpp")
        val symbols = ProjectSymbols.of(file, Rope.of(code))
        assertEquals("Cart", symbols.single { it.name == "total" }.container)
        assertEquals(listOf("total"), ProjectSymbols.find("Cart.tot", symbols).map { it.symbol.name })
        assertEquals(true, ProjectSymbols.reads("cart.h") && ProjectSymbols.reads("a.c") && ProjectSymbols.reads("a.cpp"))
    }

    @Test
    fun aFileOfC() = assertEquals(
        listOf(
            "P LIMIT", "F SQUARE", "F SWAP", "C Point", "  P x", "  P y", "C Node", "  P next", "  P flags", "E Color", "C Compare", "C Size",
            "P table", "P origin", "F compare", "F find", "F main",
        ),
        outline(
            """
            #define GUARD
            #define LIMIT 10
            #  define SQUARE(x) ((x) * (x))
            #define SWAP(a, b) { \
                int t = a; \
                a = b; }
            typedef struct { int x, y; } Point;
            typedef struct Node { struct Node *next; unsigned flags : 3; } Node;
            struct Node;
            typedef enum { Red, Green } Color;
            typedef int (*Compare)(const void *, const void *);
            typedef unsigned long Size;
            extern int elsewhere;
            static const char *table[] = { "a", "b" };
            struct Point origin = { 0, 0 };
            static int compare(const void *a, const void *b);
            struct Node *find(struct Node *from, int value) __attribute__((pure));
            int main(int argc, char **argv)
            {
                for (int i = 0; i < argc; i++) { puts(argv[i]); }
                return 0;
            }
            """.trimIndent(),
        ),
    )

    @Test
    fun macrosThatStandBeforeADeclaration() = assertEquals(
        listOf(
            "N app", "  C View", "    F View", "    F paint", "    P width", "    F operator()", "  C Handler", "  C Callback", "  C Shape", "    P sides",
            "  P square", "  C shape_t", "F lua_open",
        ),
        outline(
            """
            WARNINGS_PUSH(4251 4275)
            namespace app {
            API_BEGIN
            template <class T>
            class View {
                PRIVATE_UNLESS_TESTED:
                NON_NULL(1)
                View(int size);
                DEPRECATED("since 2", paint2) void paint() const __attribute__((cold));
                int width __attribute__((aligned(8)));
                RETURN(auto) operator () (int a) const;
            };
            DEFINE_VTABLE(view);
            typedef long (CALLBACK *Handler)(int message);
            typedef void (Callback)(int message);
            struct Shape { int sides; } square = { 4 };
            typedef struct Shape shape_t;
            WARNINGS_POP()
            }
            LUA_API int (lua_open) (void);
            """.trimIndent(),
        ),
    )

    @Test
    fun theBranchesOfAnIf() {
        // Two ways to begin a function are one function.
        assertEquals(
            listOf("F open", "F after"),
            outline("#ifdef _WIN32\nint open(int a) {\n#else\nint open(long a, int b) {\n#endif\n  return 0;\n}\nint after() { }\n"),
        )
        // Whole ones are two.
        assertEquals(listOf("F windows", "F linux", "F after"), outline("#if defined(_WIN32)\nint windows() { }\n#else\nint linux() { }\n#endif\nint after() { }"))
        assertEquals(listOf("F used", "F after"), outline("#if 0\nint dead() {\n#else\nint used() {\n#endif\n}\nint after() { }"))
        assertEquals(listOf("F c", "F after"), outline("#ifdef __cplusplus\nextern \"C\" {\n#endif\nint c(void);\n#ifdef __cplusplus\n}\n#endif\nint after(void);"))
    }

    @Test
    fun whatIsNotFinishedCostsNothingElse() {
        assertEquals(listOf("F before", "C Open", "  F half"), outline("int before() {}\nclass Open {\n  void half() {\n    if (x"))
        for (code in listOf("", "{", "}", "(", "}}} ;;", "class", "struct {", "template <", "operator", "int a(", "using", "typedef;", "#define", "#else\n#endif", "~", "::", "x<", "enum :", "public:", "[", "int (*a", "a = {", "operator(")) {
            Outline.of(Rope.of(code), CTokenizer)
        }
        // Wherever a real file breaks off.
        val file = "namespace a { template <class T> class B : public C<T> { public: B(int x) : y{x}, z(x) {} ~B(); T operator()(int a[2]) const; void (*f)(int); int y = 1, z; }; }\n#if X\nint q() {\n#else\nint q(int) {\n#endif\n}"
        for (end in file.indices) Outline.of(Rope.of(file.substring(0, end)), CTokenizer)
        for (start in file.indices) Outline.of(Rope.of(file.substring(start)), CTokenizer)
    }
}
