# JVM Aquarium

Your Java app's memory as a fish tank. The garbage collector is a shark.

It lives in your terminal, also inside IntelliJ and VS Code: the tank on the left, your normal prompt on the right.

![The tank on the left, a working terminal on the right](demo-side.gif)

## Try it
You need a JDK, version 22 or newer ([Adoptium](https://adoptium.net) has one). Your own app can run on an older Java.

Download `jvm-aquarium.jar` from this project's Releases page, open a terminal in that folder and run:

    java -jar jvm-aquarium.jar --demo

That is a pretend shop with a memory leak. For your own app, leave out `--demo` and start your app as you always do. The fish swim in by themselves.

| Add this | To get |
|---|---|
| nothing | the tank, waiting for your Java app to start |
| `MyApp` | only the app with this name |
| `--demo` | a pretend shop with a memory leak |
| `--demo-healthy` | the same shop without the leak |
| `list` | the names of your running Java apps |
| `--full` | just the tank, without the prompt beside it |
| `--shell zsh` | a different shell on the right |

If your `java` command is an old version, it looks for a newer JDK on your computer and uses that.

- **Drag the divider** to resize the tank, or press Alt+Shift+Left / Right.
- **Scroll** the right side with the mouse wheel. **Select** text to copy it, **right-click** to paste.
- **Click in the tank** to scare the fish.
- **Type `exit`** to close the tank and get your terminal back. Ctrl+C goes to whatever runs on the right, as usual.

![Just the tank, filling up with a leak](demo.gif)

## What you are looking at
- **Fish** are real objects in memory. One fish stands for a few megabytes; the exact amount is shown bottom right.
- **Your own classes always get a fish**, even when they are tiny. Those show their real size, such as "Product 62 KB", instead of a count.
- **The tank starts small** and doubles when your app needs more memory, so small apps don't get an empty one.
- **Bright fish** are your own classes and libraries. **Silver-blue fish** are Java's own.
- **Tiny white fish** are objects created since the last count.
- **The shark** appears when the garbage collector really runs, and eats what was freed. A purple shark means a full collection.
- **Fish grow** each time they survive the shark.
- **Murky water** means memory is filling up.
- **"Keeps growing"** marks a class that has only gone up lately. That can mean a leak, or just an app warming up.

## Good to know
- Prototype. Tested on Windows 10 with the terminal engines that come with IntelliJ 2026.1 and VS Code, on Linux with bash, zsh and fish, and on Macs (Apple and Intel) with bash and zsh.
- The Mac and Linux tests are automatic: nobody has used it by hand there yet, and copy and paste are untested. If you try it, please open an issue and say how it went.
- With several apps running it takes the one started last. IDEs and build tools are skipped unless you name them.
- When your app stops, the tank empties and waits for the next start.
- Programs on the right don't get the mouse; it belongs to the divider and scrolling. In full-screen programs such as `less` and `vim`, the wheel works as arrow keys.
- On Linux, copying uses `wl-copy`, `xclip` or `xsel` if you have one. Without them it asks your terminal, and not every terminal allows that. Pasting with a right-click needs one of the three.
- "Your own" means anything that isn't Java or a well-known library, so an unusual library can sneak in.
- It counts objects at most about once a second. Each count pauses your app briefly (8 to 24 ms in the demo) and takes longer on big heaps. Don't use it in production.
- A fish's age follows its class, not one particular object. A busy app that keeps replacing its objects can still grow big fish.
- When garbage collections come quickly, one shark visit can cover several.

## Build it yourself
No libraries, no build tool. With JDK 22 or newer:

    java tools/Build.java        makes dist/jvm-aquarium.jar

To test the split on Mac or Linux: `pip install pyte`, then `python3 test/split.py`.

On Windows, `aquarium.cmd` also runs it straight from the source. Delete the `out` folder after changing the code.

## Licence
[MIT](LICENSE), by Efremov Sebastian-Daniel.
