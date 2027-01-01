package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The declarations of files in TypeScript, JavaScript, Python, Rust and Go, without a language server. */
class MoreOutlinesTest {
    // Indented by the class it is in, with the letter of its kind: "C Cart", "  F total".
    private fun outline(tokenizer: Tokenizer, code: String): List<String> = Outline.of(Rope.of(code), tokenizer).map {
        assertTrue(code.startsWith(it.name, it.offset), "where ${it.name} is")
        "  ".repeat(it.depth) + it.kind.name[0] + " " + (it.owner?.let { owner -> "$owner::" } ?: "") + it.name
    }

    @Test
    fun typescript() = assertEquals(
        listOf(
            "C Cart", "  P items", "  P count", "  P onChange", "  F handle", "  F constructor", "  P total", "  F add", "  F delete", "  F list", "  P #secret",
            "I Item", "  P name", "  F price", "  F of", "  P left", "  P right", "E Size", "C Id", "N shop", "  F open", "  P hours", "F main", "F load", "F twice", "P LIMIT", "F pick", "C Page", "  P state", "  F render",
        ),
        outline(
            ScriptTokenizer.TypeScriptTags,
            """
            import { a, b } from "./b"
            // class Commented {}
            @Component({ selector: "cart" })
            export default class Cart<T extends { id: number }> extends Base<{ a: 1 }> implements Other {
                private readonly items: T[] = []
                static count = 0;
                onChange?: (n: number) => void
                handle = async (event: Event): Promise<void> => {
                    const inside = 1
                    function deeper() {}
                }
                constructor(private x: number) { super(); }
                get total(): number { return this.items.length }
                set total(n) { }
                @Input() async add(item: T): Promise<void>
                add(item: T) { if (item) { this.items.push(item) } }
                delete(at: number) { delete this.items[at] }
                protected async *list() { yield 1 }
                #secret = 2
                [key: string]: unknown
                static { Cart.count = 1 }
            }
            interface Item {
                name: string,
                price(): number
                readonly of: () => string
                new (a: string): Item
                left: Map<string, Id>
                right: Pair<A, B>, readonly [Symbol.species]: Id
                (b: string): void
                new <T>(b: T): Item
            }
            const enum Size { S, M }
            export type Id = string
                | Set<string>
            declare namespace shop { function open(): void; const hours: number }
            function main()
            {
                const x = { run() {} }; class Local {}
                var local = 1
            }
            export const load = async () => { }, LATER = 1
            const twice = (x: number): number => 2 * x
            export const LIMIT: number = twice(
                3)
            let pick = <T,>(x: T) => x
            const { one, two } = b
            describe("a", () => { it("b", function named() {}) })
            class Page extends Component { state = { open: false }; render() { return <div onClick={() => { }}>class No {'{'}</div> } }
            """.trimIndent(),
        ),
    )

    @Test
    fun python() = assertEquals(
        listOf("P LIMIT", "P name", "C Cup", "  P size", "  P kind", "  C Meta", "    P order", "  F __init__", "  F brew", "  F full", "F load", "F fallback", "C Pot", "F last"),
        outline(
            PythonTokenizer,
            """
            '''A module
            class No: pass
            '''
            import os
            LIMIT = re.compile(r'\'[("]')
            LIMIT = 4
            name: str = "a"
            name.x = 1
            a, b = 1, 2
            @dataclass(
                frozen=True,
            )
            class Cup(Base,
                      metaclass=Meta):
                size: int
                kind = "tea"

                class Meta:
                    order = 1
            # a comment further out
                def __init__(self, x={
                    "a": 1,
                }):
                    self.x = x
                    y = 1
                    def inner(): pass
                    class Local: pass
                async def brew(self): return 1
                @property
                def full(self) -> bool:
                    return True
            try:
                import fast
                def load(): pass
            except ImportError:
                def fallback(): pass
            class Pot: pass
            if LIMIT == 3: print("x")
            total = \
            def_ = 1
            def last(): ...
            """.trimIndent().replace("total = \\\ndef_ = 1\n", ""),
        ),
    )

    @Test
    fun rust() = assertEquals(
        listOf(
            "N tea", "  C Cup", "    P name", "    P seen", "    P f", "C Unit", "C Pair", "E Kind", "I Brew", "  F minutes", "  F brew", "  C Out", "F Cup::new", "P Cup::MAX", "F Cup::fmt", "F Cup::each", "F puts", "P environ", "F called", "P LIMIT", "P COUNT",
            "F twice", "C Alias", "F square", "F main",
        ),
        outline(
            RustTokenizer,
            """
            use std::{fmt, collections::HashMap};
            mod other;
            pub mod tea {
                #[derive(Debug)]
                pub struct Cup<'a, T: Into<String>> where T: Clone {
                    pub(crate) name: &'a str,
                    seen: HashMap<String, Vec<T>>,
                    f: fn(a: i32) -> i32,
                }
            }
            struct Unit;
            struct Pair(i32, pub i32);
            enum Kind { Green { leaves: u8 }, Black(i32) }
            pub trait Brew: Send + 'static {
                fn minutes(&self) -> u32;
                fn brew(&self) { let x = 1; fn inner() {} }
                type Out;
            }
            impl<'a, T: Into<String>> Cup<'a, T> {
                pub const fn new() -> Self { Cup { name: "" } }
                const MAX: usize = 3;
            }
            impl<T> fmt::Display for tea::Cup<'_, T> where T: Brew {
                type Err = ();
                fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result { write!(f, "fn no() {{") }
            }
            unsafe impl<F: Fn(i32) -> i32> Each for &mut Cup<F> { extern "C" fn each(self) -> impl Iterator<Item = u8> { } }
            unsafe extern "C" { pub fn puts(s: *const u8) -> i32; static environ: u8; }
            pub extern "C" fn called() {}
            const LIMIT: [u8; 2] = [1, 2];
            static mut COUNT: u32 = { 1 };
            const _: () = ();
            pub async unsafe fn twice<const N: usize>(x: i32) -> Option<i32> where i32: Copy { Some(2 * x) }
            type Alias = HashMap<u8, u8>;
            macro_rules! square { (${'$'}x:expr) => { fn no() {} }; }
            lazy_static! { static ref NO: u8 = 1; }
            fn main() { struct Local; }
            """.trimIndent(),
        ),
    )

    @Test
    fun go() = assertEquals(
        listOf(
            "C Cup", "  P Name", "  P x", "  P y", "  P next", "I Brewer", "  F Brew", "  F Stop", "C Stack", "  P items", "C Row", "C Alias", "C Minutes", "F Cup::String", "F Stack::Push", "F Row::Len", "F Map",
            "P Limit", "P a", "P b", "P One", "P Two", "P Four", "P table", "F main",
        ),
        outline(
            GoTokenizer,
            """
            // Package tea
            package tea

            import (
            	"fmt"
            )

            type Cup struct {
            	Name string `json:"name"`
            	x, // how far
            	y int
            	fmt.Stringer
            	*Base
            	Other `json:"-"`
            	next struct {
            		Deep int
            	}
            }

            type Brewer interface {
            	Other
            	Brew(cups ...int) (n int, err error)
            	Stop()
            }

            type Stack[T any] struct{ items []T }
            type (
            	Row   [8]int
            	Alias = Cup
            	Minutes func(a int) error
            )

            func (c *Cup) String() string { return "func no() {" }
            func (s *Stack[T]) Push(x T) { type local struct{} }
            func (Row) Len() int {
            	return 8
            }
            func Map[T, U any](xs []T, f func(T) U) []U { return nil }

            const Limit = 3
            var a, b = 1, 2
            const (
            	One = iota |
            		other.Two |
            		Three
            	Two
            	_
            	Four int = 4
            )
            var table = map[string]int{
            	"x": 1,
            }

            func main() {
            	var inside = 1
            }
            """.trimIndent(),
        ),
    )

    // What is being typed has no end yet; there is still an answer, and it comes soon.
    @Test
    fun codeWithoutItsEnd() {
        val pieces = listOf("class A {", "interface B<", "const a = (", "a = <", "type X = [", "impl<", "struct C {", "fn f(", "func (", "type (", "x: ", "def f(", "class P(", "export ", "=> ", "{", "}", "(", ")", "\n", ", ", "static ", "get ")
        for (tokenizer in listOf(ScriptTokenizer.TypeScriptTags, PythonTokenizer, RustTokenizer, GoTokenizer)) {
            for (piece in pieces) Outline.of(Rope.of(piece.repeat(3000)), tokenizer)
            for (seed in 1..300) {
                val random = kotlin.random.Random(seed)
                Outline.of(Rope.of(List(40) { pieces.random(random) }.joinToString("")), tokenizer)
            }
        }
    }
}
