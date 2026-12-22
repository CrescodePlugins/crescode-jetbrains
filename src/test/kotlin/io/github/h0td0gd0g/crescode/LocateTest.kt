package io.github.h0td0gd0g.crescode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

/** The same cases as crescode-vscode (test/locate.test.js). */
class LocateTest {
    /** The line on which a function is found, counted from 1; 0 when it is not. */
    private fun line(file: String, name: String, text: String): Int {
        val found = locate(text, file, name) ?: return 0
        val own = name.split(".", "::").last()
        assertTrue("$name: column", text.split("\n")[found.line].substring(found.column).startsWith(own))
        return found.line + 1
    }

    @Test
    fun python() {
        val code = """
            |from x import login
            |# def login(): old
            |login()
            |async def login(a):
            |    relogin()
            |
            |class User:
            |    def save(self):
            |        pass
            |
            |class Other:
            |    def save(self): pass
            |    def only(self): pass
            |
            |def 保存(): pass
        """.trimMargin()
        assertEquals(4, line("a.py", "login", code))
        assertEquals(8, line("a.py", "User.save", code))
        assertEquals(12, line("a.py", "Other.save", code))
        assertEquals(0, line("a.py", "User.only", code))
        assertEquals(15, line("a.py", "保存", code))
        assertEquals(0, line("a.py", "relogin", code))
        assertEquals(0, line("a.py", "log", code))
    }

    @Test
    fun cAndCpp() {
        val code = """
            |#include "x.h"
            |int add(int a, int b);
            |int late(int a,
            |         int b);
            |static int
            |  helper = add(1, 2);
            |void run() {
            |  return add(1, 2);
            |}
            |int add(int a,
            |        int b)
            |{
            |  if (add(a, b)) { }
            |  auto x = late(1, 2);
            |}
            |std::vector<int> User::names() const {
            |}
            |User::User(int id) : id(id) {
            |}
            |struct Node {
            |  int size() const { return n; }
            |  void later();
            |};
            |template <typename T> T *make(T value) noexcept { return 0; }
        """.trimMargin()
        assertEquals(10, line("a.cpp", "add", code))
        assertEquals(0, line("a.cpp", "late", code))
        assertEquals(7, line("a.cpp", "run", code))
        assertEquals(16, line("a.cpp", "User::names", code))
        assertEquals(16, line("a.cpp", "User.names", code))
        assertEquals(18, line("a.cpp", "User::User", code))
        assertEquals(21, line("a.cpp", "Node.size", code))
        assertEquals(0, line("a.cpp", "Node.later", code))
        assertEquals(22, line("a.h", "Node.later", code))
        assertEquals(24, line("a.cpp", "make", code))
        assertEquals(3, line("a.h", "late", code))
    }

    @Test
    fun javaScriptAndTypeScript() {
        val code = """
            |import { load } from './x';
            |load(() => { });
            |test('x', () => { load(1); });
            |export async function load<T>(a: T): Promise<T> {
            |}
            |export const save = async (x) => { };
            |class Store {
            |  private open(id: string): void {
            |  }
            |  close = () => { };
            |}
            |if (check(1)) { }
        """.trimMargin()
        assertEquals(4, line("a.ts", "load", code))
        assertEquals(6, line("a.ts", "save", code))
        assertEquals(8, line("a.ts", "Store.open", code))
        assertEquals(10, line("a.ts", "Store.close", code))
        assertEquals(0, line("a.ts", "check", code))
        assertEquals(0, line("a.ts", "test", code))
    }

    @Test
    fun otherLanguages() {
        assertEquals(2, line("a.go", "Save", "Save()\nfunc (u *User) Save() {"))
        assertEquals(2, line("a.go", "User.Save", "func (o *Other) Save() {\nfunc (u *User) Save() {"))
        assertEquals(3, line("a.rs", "User.save", "fn save() {}\nimpl User {\n    pub fn save(&self) {}\n}"))
        assertEquals(3, line("A.java", "A.run", "class A {\n  void go() { run(); }\n  public void run() throws X {\n  }\n}"))
        assertEquals(2, line("a.kt", "run", "run()\nprivate fun run() {"))
        assertEquals(2, line("a.sh", "build", "build\nbuild() {"))
        assertEquals(2, line("Makefile", "build", "all:\nbuild: x"))
    }

    @Test
    fun oddNamesAndHugeLinesDoNoHarm() {
        assertNull(locate("x", "a.py", ""))
        assertNull(locate("x", "a.py", "..."))
        assertNull(locate("a(b", "a.c", "a(b["))
        val start = System.nanoTime()
        locate("a ".repeat(200000) + "(", "a.cpp", "zz")
        locate("a ".repeat(200000) + "zz(", "a.cpp", "zz")
        locate("f(".repeat(100000), "a.ts", "f")
        locate("class " + "x ".repeat(50000), "a.ts", "User.save")
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 3000)
    }

    @Test
    fun pathsStayInsideAndAddressesOnThisComputer() {
        assertEquals("etc/passwd", relativePath("../../etc/passwd"))
        assertEquals("user.cpp", relativePath("./src/../user.cpp"))
        assertEquals("src/a.py", relativePath("C:\\src\\a.py"))
        assertEquals("http://localhost:9000", originOf("http://localhost:9000/x"))
        for (bad in listOf("", "x", "https://example.com", "http://localhost.example.com", "http://localhost@example.com", "file:///etc")) {
            assertThrows(bad, CrescodeException::class.java) { originOf(bad) }
        }
    }

    @Test
    fun bothLanguagesHaveTheSameTexts() {
        val (en, ja) = listOf("", "_ja").map { suffix ->
            Properties().apply { load(LocateTest::class.java.getResourceAsStream("/messages/CrescodeBundle$suffix.properties")!!.reader()) }
        }
        assertEquals(en.keys, ja.keys)
        for (key in en.keys) {
            val places = { p: Properties -> Regex("""\{\d}""").findAll(p[key] as String).map { it.value }.toSortedSet() }
            assertEquals("$key", places(en), places(ja))
        }
    }
}
