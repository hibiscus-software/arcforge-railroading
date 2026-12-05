# Arcforge: Railroading

An addon to [Arcforge](https://github.com/zagdrath/arcforge) for Minecraft 26.3 on NeoForge. It adds railway track that
you lay in straight runs or as smooth curves, picked out with a live preview before you build, and the first of the
stock to run on it: a locomotive you can drive, and a tank car to couple to it.

There are no signals yet.

**Requires:** Arcforge 2.7.0 or later, on NeoForge 26.3.

## Track

Track is three blocks wide, with wooden ties and steel rails. It's carried as **Track** items, found in the
**Arcforge: Railroading** creative tab. There's no crafting recipe yet.

### Laying straight track

Use Track on the ground to place one block. It runs the way you're facing, snapped to the nearest of eight directions:
along a block axis, or diagonally when you face within 22.5° of a diagonal. Track needs a solid block beneath it, and
breaks if that block goes. Mobs treat track like vanilla rails: one that isn't on track already won't step onto it.

### Building curves

1. **Pick a start.** Use Track on a track block. The end of it you're looking towards is where the new track leaves
   from. Or use it on a curve, to start from a point on the curve itself (see below). The action bar reads
   *Start selected*.
2. **Aim where it should end.** A see-through ghost of the track follows your aim, up to 64 blocks away:
   - Aim at another track block to join it.
   - Aim at a curve to end on it, joining it at a point along it.
   - Aim at the ground to end on a new block there. The track arrives the way you're facing, so to aim a curve, look
     along where you want it to go.

   The ghost is **green** when it can be built, with its radius, length and cost on the action bar. It's **red** when
   it can't, with the reason, and anything in the way is outlined.

   When you aim at the ground, the blocks around your aim are tiled green or red too, showing which would make a valid
   end arriving the same way.
3. **Build it.** Use Track again and exactly what the ghost showed is built.

Sneak-use clears the selection. So does changing dimension, or breaking the start block.

When the start and end line up, the build is a straight run of track blocks. Otherwise it's a curve: a smooth arc that
leaves and joins the track at both ends in a straight line. Curves can climb, levelling out at both ends.

The arc is as tight as the limits allow (the minimum radius, or wider when it climbs), and the rest of the way is laid as
straight track before and after it, so curves of the same turn look alike. Hold the **Widest Curve** key (Left Alt unless you change it in Controls) to build the widest arc that fits
instead; then only the longer side of a turn gets straight track. The ghost changes as you press it.

A track end can take more than one curve, which makes a junction: pick an end that already has a curve, or carries on
as straight track, and build another from it. A curve may pass over other track, so it can branch off a line. Where a track end splits (the line carrying on and
curves leaving it, or only curves: a wye) it's built as a turnout, from the end of the block it leaves to where every
route is 3 blocks from the next: stock rails along the outside, switch blades that start as knife-edge tips against them
and thicken as the routes part, closure rails, a frog with flangeway gaps, wing rails and a vee nose wherever two rails
cross, guard rails across from each frog, and long timbers under all the routes. Three-way turnouts work the same way.
The straight blocks a turnout covers leave their drawing to it. The ghost shows the turnout a curve will make.

Track can start and end on a curve as well, so a curve can carry junctions anywhere along it, and so can the tracks
that leave it: a yard ladder, with a body track off every junction. Use Track on a curve and the start is a point on
it, taken to the nearest half block along the curve (or to its middle); the new track leaves the curve there, heading
whichever way along it you're looking. Aim the ghost at a curve and the track ends on it the same way, joining it
travelling the way you're looking along it if that can be built, and the other way if only that can. The new track
is tangent to the curve where they meet, and a turnout is built there as at a track block's end, with the curve as its
through route in place of the straight line; the ghost shows it. The curve itself doesn't move: it becomes two curves
that meet at the junction, sharing its cost, and the junction costs nothing. Aim within a block of a junction that's
already there and it's that junction the track starts from or ends at, so one can take more than one track.

A junction on a curve has to be on level track, 3 blocks or more from both the curve's ends, and clear of the turnouts
and crossings already on it: your aim is moved along the curve to the nearest place that is. Its turnout needs room too:
the new track and the curve have to be 3 blocks apart before either of them ends. With no block to click, its switch is
thrown from a switch stand or from the cab: use a Switch Stand on any of the junction's tracks to pick its switch, then
on the ground beside its points.

A turnout's switch is set for its through route to start with: the straight line, or at a junction on a curve the curve
carrying on (with neither, the rightmost). It's thrown at its switch stand, or from the cab (see below). Use a Switch
Stand on the turnout's track to pick its switch, then on the ground beside its points, in line with them and 2 to 4
blocks out from the track, to put the stand there. Use the stand to set the switch for the next route along: the blades
swing across, and trains will take the route it's set for.

A straight run laid across track running another way makes a crossing, built as a diamond: the first line's ties under
the square where the lines overlap, and both lines' rails cut a flangeway clear of each other where they cross. It breaks
for both lines' Track. Curves can't start or end on a crossing, and track with curves can't be crossed. A curve crossing
other track along the way is cut the same way where its rails cross the other track's.

A curve can't be built when:

| Reason | Limit (default) |
|---|---|
| It's sharper than the minimum radius anywhere along it | radius 6 blocks |
| It's too long | 64 blocks, straight runs included |
| It's too steep at its steepest point | 1 in 4 |
| It climbs or falls too far | 8 blocks |
| It turns more than 90°, or the ends point away from each other | — |
| Something solid is in its path, or in the block above it (track doesn't count) | — |
| The same curve is already built | — |
| It starts or ends on a curve that climbs | — |
| It starts or ends on a curve too near the curve's end, or within a turnout or a crossing on it | 3 blocks from the end |
| A block is in the way where it would meet the curve | — |
| It meets a curve but stops before the two are far enough apart for the turnout | 3 blocks apart |
| You don't have enough Track | — |

### Paving

Hold a full block (stone, planks, concrete and the like) in your offhand while you build, and it's laid under the new
track: across its full width, under its new blocks and under the curve, following the curve as it climbs. It only fills
free space (air, water, plants), never replacing anything solid, and each block laid costs one from your inventory. As
the paving is a floor, track can cross a gap it fills. The ghost shows where it goes, and the action bar how much.

### Cost and breaking

A curve costs one Track per block of its length, rounded up. Each track block placed with it costs one more. Creative
mode builds for free.

Breaking either end block of a curve removes the curve and drops the Track it cost along its length, plus the block
itself. You can also aim at a curve directly: it's outlined like a block. Hold attack to mine it, as you would a block;
it cracks as you go, and takes four times as long as its end block with the same tool. It drops the same refund. In
creative mode a click breaks it straight away. Middle-click picks Track.

Breaking a track that leaves or joins a curve partway along mends the curve: left with nothing else there, its two
parts become the one curve again, exactly as it was, and the junction goes. Breaking one part of the curve instead
leaves the other joined end to end with the track that met it there. A junction lasts as long as any track ends at it.

### Structures

Track and its curves can be saved with structure blocks and placed elsewhere, mirrored or rotated: the curves turn with
the blocks, and so do the junctions on them. A copy that leaves out one end of a curve drops that curve when it's
placed, and a junction copied without any of its tracks' other ends isn't placed at all.

## Stock

There are two kinds of stock: **locomotives**, which move themselves, and **rolling stock**, which they pull and push.
Both are carried as **Stock** items, one for each locomotive or wagon there is, found in the
**Arcforge: Railroading** creative tab. There's no crafting recipe yet. There are eight so far: the **EMD MP15DC**, a
diesel-electric switcher in Burlington Northern green; the **EMD GP38-2**, a 2,000 hp diesel-electric road engine as
Milwaukee Road 363, in orange and black; the **EMD SD9043MAC**, a 4,300 hp wide-cab diesel-electric on two three-axle
trucks, as Canadian Pacific 9100 in red; the **EMD SD60M**, a 3,800 hp wide-cab diesel-electric with the three-pane
windshield, on the same trucks, as BNSF 1409 in orange and black; the **DOT-111 Tank Car (23,000 gal)**, for liquids; the
**DOT-112 Tank Car (33,700 gal)**, a pressure car, for gases; the **Covered Hopper (3-Bay)**, for items; and the
**Boxcar (50 ft)**, for items too, which you can walk into.

A locomotive is one of three kinds by what moves it: **diesel-electric**, whose diesel engine turns a generator that
feeds the motors on its axles; **steam**, which boils water over a coal fire; and **electric**, which runs on FE. The
MP15DC, the GP38-2, the SD9043MAC and the SD60M are diesel-electrics. Steam and electric locomotives work (see [Adding stock](#adding-stock)), but none is in
the mod yet.

### Putting stock on the track

Use the item on a track block. The stock stands with its middle over that block and its front the way you're looking
along the track (at a crossing, along whichever line you're looking nearer to). Its trucks go on the rails either side
of there, wherever the track leads: round curves, and through turnouts the way their switches are set. Each truck turns
to follow the rails under its own wheels, and the body rides between the two, as the real thing does.

It can't be placed when:

| Reason | |
|---|---|
| The track ends before all its wheels are on it | An MP15DC needs about 7 blocks of track each side of its middle, the tank car and the GP38-2 about 9, the SD60M about 12, the SD9043MAC about 14 |
| Other stock is in the way | On the same track, or one that crosses it; the next line over is fine |

It can only be put down on track blocks, not partway along a curve, though it can reach onto one. It stands with its
brake on.

### Driving

All the locomotives are driven the same way. What follows is the MP15DC; the GP38-2's, the SD9043MAC's and the SD60M's
cabs are rooms too, with the chair on the right of the floor and the same control stand beside it (in the SD9043MAC the
stairs up from its nose come through the floor between the two; in the SD60M, to the left of the stand).

The MP15DC is driven from the **Engineer Chair** in its cab, on the raised platform along its right side. The cab is a room: open one of its doors
(see below), walk in, look at the chair and use it to sit down, and sneak to get up again, onto the floor behind the control stand.
The chair swivels: it turns with you as you look round the cab, and you turn with the locomotive as it goes round a curve. From the seat your movement keys work the locomotive's
controls, shown on the driver's panel in the bottom right corner of the screen (below):

| Key | |
|---|---|
| Forward | Lets the dynamic brake off, a notch at a time while held, and then opens the throttle, to notch 8 |
| Back | Closes the throttle, then puts the dynamic brake on |
| Left, Right | Move the reverser a step towards reverse or towards forward. Only with the throttle closed |
| Sound Horn (H) | Sounds the horn, for as long as it's held |
| Bell On / Off (B) | Starts the bell ringing, and stops it |

With the reverser in neutral, which is where it starts, the throttle still opens: the engine speeds up, louder and
smokier and burning more, and the locomotive goes nowhere. The controls stay as you leave them:
get out with the throttle open and the locomotive carries on without you.

While you're in the seat the **driver's panel** is in the bottom right corner of the screen, on a dark see-through
ground like the game's own:

```
 THR    DYN    FUEL    REV
 ----   ----   |  |     F
 ----   ----   |  |    [N]
 ----   ----   |##|     R
 ####   ----   |##|
 ####   ----   |##|
 ####   ----   |##|    42
 ####   ####   |##|   km/h
 ####   ####   |##|
  5      2     74%
 HORN   BELL
 * Running
```

- Two ladders of eight rungs, a rung to a notch: the throttle's (`THR`), green, and the dynamic brake's (`DYN`),
  amber. Each is lit from the bottom up to the notch it's in, with that notch's number under it.
- Beside them a gauge for what the engine runs on: a diesel's fuel (`FUEL`), a steam engine's water and coal (`WTR`,
  `COAL`), an electric one's charge (`PWR`). It's filled as far as the tank is full, with how full that is in a hundred
  under it, and turns red when it's down to a tenth.
- Beside that the reverser (`REV`): `F`, `N` and `R` one above another, the one it's in boxed.
- Under those the speed, in km/h.
- Under the ladders, `HORN` and `BELL`, lit while the horn sounds and the bell rings.
- Along the foot, a lamp and a word for the engine: grey and `Engine Off`, amber and `Starting`, green and `Running`,
  or red and what it's out of.

It keeps clear of the hotbar: on a screen too narrow for it to stand beside the hotbar, it stands above it.

Seen from outside (F5) while you drive, the view is of the locomotive, not of you: it turns about the locomotive's
middle as you look round, and the **scroll wheel** brings it in and takes it out, from 6 blocks off to 64. It starts 16
off, and stays where you leave it. The engine is as loud to its driver from out there as from the seat.

The same three controls have handles on the **control stand**, which stands right of the cab's middle with its face to
the engineer. They're on its front two thirds, whose face is turned a little towards the chair: the **Dynamic Brake**
at the top and to the left, the **Throttle** under it to the right and the **Reverser** under the throttle, each
swinging in its own slot. They stand where the controls are set, however they were moved, so the keys move the handles
too. Look
at a handle, from the chair or standing by the stand, and the strip names it, shows its places with the one it's in
picked out in green, and says how to move it:

```
Throttle
0 / 1 / 2 / 3 / 4 / 5 / 6 / 7 / 8
[Scrollwheel]
```

Nothing on stock is looked at through the stock itself: a handle, a door, the chair or a tank behind a wall, a window
or a shut door isn't named and isn't worked.

Turn the scroll wheel while you look at it: up for the next place, down for the one before. The Reverser's places are
`Reverse / Neutral / Forward`. The handles keep the keys' rule: the reverser moves only with the throttle closed.

The handle named is the one under the crosshair, by its own shape; with the crosshair in the gap between two, the one
it's nearer.

Every locomotive has a **horn** and a **bell**. The horn is a five-chime air horn: hold the **Sound Horn** key (H
unless you change it in Controls) in the seat and it comes on, its chimes speaking one after another, holds its chord
for as long as the key is down, and dies away with its echo when you let go. The **Bell On / Off** key (B) starts the
bell ringing, two and a half strikes a second, and stops it. Both are heard from the locomotive by everyone near it:
the horn from 192 blocks off, fainter with distance, and the bell from 48
blocks. The horn is the loudest thing a locomotive has, and the bell rings well under it. The horn stops when whoever's sounding it lets go, gets up or leaves; the bell rings on after its driver has
got out, as the controls stay as they're left, until someone turns it off.

The control stand has handles for the two as well, on the box at its back end, by the engineer: the **Horn**, a lever
with a bright ball, at the top, and the **Bell**, a brass knob, at the bottom. Look at the Horn and the strip says
`Hold [Right Click] to Sound`: it sounds while the use key is held. Look at the **Bell** and it says
`[Right Click] to Ring`, or `to Silence`: each use turns it on or off. Their places are `Off / On`. Like the other
handles they're worked by anyone in the cab, not only the driver, and move as they're worked, whoever works them and
however.

### Lights

Between the Horn and the Bell are three small switches, one under another: **Front Light**, **Rear Light** and
**Ditch Lights**. Look at one and scroll the wheel, as for the throttle: each has three places, `Off / Dim / Bright`,
and stays where it's left, with nobody aboard too. The front and rear lights are the headlights at each end; the
ditch lights are the pair low on the front, either side of the coupler, that light the sides of the track.

A lit lamp glows, whatever light it stands in, more when it's bright. And it lights the world: a headlight lights the
track a little way ahead when it's dim and some thirty blocks of it when it's bright, and a ditch light lights the
ground just ahead and to its own side, more brightly when it's bright. The light moves with the locomotive and goes
out when the lamp is switched off or the locomotive is taken off the track.

The game has no light that moves, so the light is made of its own invisible light blocks, which the locomotive puts in
the air ahead of its lamps and takes away again behind it. Only air is ever taken for one and only a light block is
taken away, so nothing you've built is touched; where they are is saved with the trains, so none is left behind after
a restart. A lamp that faces a wall lights nothing past it.

The engine has to be running. The **Start / Stop Engine** key (I by default) starts it from the seat: the MP15DC's
starter cranks it for three seconds, with the sound of it and thick white smoke from its stacks, and then it runs,
picking itself up to its idle over the next two. The same key stops it. While it's off the panel says `Engine Off` by a grey lamp, and while it's cranking `Starting` by an amber one; the throttle
does nothing until it runs. It stays as you leave it, running or stopped.

A locomotive needs what it runs on (see [Fuel](#fuel)): out of it, the engine stops, the panel says what it's out
of by a red lamp (`No Fuel`, `No Water`, `No Coal`, `No Power`), and it won't start again until it has some.

You hear the engine and see its exhaust from wherever you are, and both follow the throttle. At an idle it turns over
slowly and quietly, with a little smoke from the two stacks on the hood. Each notch brings the engine's speed up, from
315 rpm to 900 in notch 8, easing from one to the next, and louder; and more smoke, leaving faster. The smoke leaves
the stack going up and going the way the locomotive is, and the air stops it and spreads it: from a moving locomotive
it lies back along the train. Where a locomotive's model has them, the fans on its roof turn while the engine runs,
faster with each notch: they take three seconds to spin up and six to run down.

The smoke's colour says how the engine is burning:

| Smoke | When |
|---|---|
| White, and thick | The engine is cold: started cold, or idling cold. It thins and greys as the engine warms, which takes five minutes at an idle and one at full power; stopped, it takes twenty minutes to go cold again |
| A light grey haze | A warm engine at a steady load, in any notch |
| Black | For a couple of seconds whenever the throttle is opened, the blacker the more notches at once |
| Slightly blue grey | A warm engine left idling a long while: it comes on after a minute and is all there after three, and clears when the throttle is opened |

Each notch of the throttle is a share of the engine's pull and power, small in the low notches, and a speed it won't
pull beyond, an eighth of the locomotive's top speed a notch. So an MP15DC on its own settles at about 12 km/h in notch
1, 25 in notch 2, and so on up to about 100 in notch 8, just under its top speed of 105 km/h (65 mph); a train behind
it, or a climb, settles it lower, and a descent runs it on. For these speeds a block counts as a metre.

It follows the track wherever that leads: round curves, and through each turnout the way its switch is set as its
front wheels (or, backing, its rear ones) reach it. A switch thrown under it doesn't part its trucks, or its train. At
the end of the track, or against other stock, it stops dead, coupler to coupler. Its wheels turn as it rolls.

Trains are part of the world, not of its chunks: one left running carries on where nobody is, on track that isn't
loaded, and is there when you catch up with it.

### Doors and the chair

Look at a part of a stock you can use and a strip between the crosshair and the hotbar says what it is and what using
it does:

```
Front Cab Door
[Right Click] to Open
```

The MP15DC has a **Front Cab Door**, on the left beside the hood, up two steps from the walkway, and a **Rear Cab
Door**, in the middle of the back wall, up the steps between the aprons. Using one swings it open into the cab, with a
sound, and using it again shuts it; it stays as it's left, for everyone. Shut, a door is as solid as the wall; open,
you walk through its doorway. The cab's windows are glass you see through, from outside and from in.

The GP38-2's **Front Cab Door** is on the left too, at the cab's corner beside the short hood: up a step from the
walkway onto the battery box, and in. Its **Rear Cab Door** is at the right of the back wall, beside the long hood, up
two steps from the walkway.

The SD9043MAC has a **Rear Cab Door**, at the right of the cab's back wall: along the right walkway, up the two steps
onto the raised walk beside the tall hood, and in. And a **Nose Door**, in the nose's right front face, off the platform
at the front: it swings in against the wall of a passage through the nose, which goes up two steps, under the
windshield, and a third out of a stairwell in the cab's floor, between the control stand and the chair.

The SD60M has the same two. Its **Rear Cab Door** is at the right of the cab's back wall, up two steps from the right
walkway. Its **Nose Door** is in the nose's left front face, off the platform at the front: it swings in against the
wall of a passage through the nose, which goes up a step, under the windshield, and another out of a stairwell in the
cab's floor, to the left of the control stand. Its step wells, one at each corner, have four treads up to the platforms.

Each end of the SD9043MAC has a platform, before the nose and at the end of the dynamic brake hood, railed across its
end but for a gap in the middle, with a step well at each corner climbed from the side: three treads up, and on in onto
the platform, or along a walkway. The front platform is walked across, before the nose; the rear one isn't, the hood's
end standing too near the rail, so each of its corners is for its own side's walkway.

### Fuel

The MP15DC burns Arcforge's **Diesel**, from its tank under the frame between the trucks. Look at the tank and the
strip says `Diesel Tank` / `[Right Click] to Open`: using it opens the tank, which is Arcforge's Fluid Tank screen
without its side tabs. Put a bucket (or anything else that holds fluid, such as a Canister) of Diesel in the top slot
and it's emptied into the tank, the empty going to the bottom slot; put an empty one in and it's filled from the tank.
The gauge and the panel beside it show what's in it, in mB, and pointing at the gauge says what the engine is doing
with it. The locomotive is placed with its tank empty, and what's in it is kept with it in the world.

The numbers are the real locomotive's, a mB counting as a litre (a bucket is a cubic metre, as a block is):

- The tank holds **4,164 mB**: 1,100 US gallons.
- The engine burns nothing while it's off or being started.
- Running with the throttle closed it idles on **15 mB an hour** (4 gallons).
- In a notch it turns faster and is loaded by what its motors draw, up to that notch's share of its 1,119 kW (1,500
  hp): about 33 mB an hour pulling in notch 1, 58 in 2, 94 in 3, 136 in 4, 184 in 5, 236 in 6, 290 in 7 and **341 in
  notch 8** (90 gallons). Standing at a stall, or running light at its notch's speed, it burns less: the motors draw
  only what the pull at that speed takes.
- Out of fuel the engine stops and the locomotive coasts. Fill the tank and start it again.

The GP38-2's are its own: a **6,435 mB** tank (1,700 US gallons), **20 mB an hour** idling, and **455 in notch 8** with
its 1,491 kW (2,000 hp) loaded. The SD9043MAC's: a **21,955 mB** tank (5,800 US gallons), **19 mB an hour** idling,
and **757 in notch 8** with its 3,207 kW (4,300 hp) loaded. The SD60M's: an **18,927 mB** tank (5,000 US gallons),
**19 mB an hour** idling, and **697 in notch 8** with its 2,834 kW (3,800 hp) loaded.

That's real time, so a full tank is about twelve hours of play in notch 8 and far longer switching. `fuelUse` in the
config multiplies what's burnt (72 makes it a day's fuel in a Minecraft day).

A steam locomotive has two stores opened the same way, on the same screen: its water tank, filled like the Diesel
Tank, and its coal bunker, whose top slot takes coal a piece at a time (Coal and Charcoal 100 kg, a Block of Coal 900;
Arcforge's coal coke, petroleum coke and bio coal too). It needs both to run. An electric locomotive has its battery,
whose top slot drains what holds FE until it's empty and passes it to the bottom slot.

### Tank cars

The **DOT-111 Tank Car (23,000 gal)** carries fluid. Look at its tank and the strip says
`DOT-111 Tank Car` / `[Right Click] to Open`: it opens on the same screen as a locomotive's tank, and is filled and drained the same way.
It holds **512,000 mB** of any one liquid, but not a gas, which wants a pressure vessel. What's in it is weight, at
the fluid's own density, and full it weighs what the real car's 23,000 US gallons (87,064 litres) do: full of water the
car is 87 tonnes heavier than its 29.5 empty, and the train pulls away, climbs and stops as that much more.

The **DOT-112 Tank Car (33,700 gal)** is the pressure car: longer, black, with no outlet underneath, its valves under
the housing on top between the running boards. Its tank (`DOT-112 Tank Car` on the strip) opens the same way and
holds **750,000 mB** of any one gas, but no liquid: fill it and drain it with Arcforge's Gas Cartridges, as a
Pressurized Cylinder's slots do. A gas weighs nothing of its own in the game, so the car's load weighs what the real
one's does, whichever gas it is: full, its 33,700 US gallons (127,568 litres) of liquefied petroleum gas, 65 tonnes on
top of the 45.4 it weighs empty.

### The covered hopper

The **Covered Hopper (3-Bay)** carries items. Look at its body and the strip says
`Covered Hopper` / `[Right Click] to Open`: it opens as one big chest of **162 slots**, three double chests' worth, in
nine rows of eighteen over your own inventory. Any item goes in any slot, and everyone who opens it sees the same
slots. What's in it is weight: each stack counts as the share of a full one it is, and with every slot full the car
carries the real one's 91 tonnes on top of the 28.2 it weighs empty. Its hatches and its gates don't work yet: it's
loaded and emptied by hand.

### The boxcar

The **Boxcar (50 ft)** carries items too, and it's a room. Each side has a sliding door: look at it and the strip says
`Right Door` or `Left Door` / `[Right Click] to Open`, and it rolls back along its track, clear of the doorway, in a
second and a half; use it again and it rolls shut. Two steps hang under each doorway: walk at them from the ground and
you climb in onto a plank floor, between plywood-lined sides and ends, under the roof. A shut door is a wall, from
outside and from inside, and both doors work from inside too.

Look at its body from outside, or in through an open doorway, or at its floor or its walls from inside, and the strip
says `Boxcar` / `[Right Click] to Open`: one big chest of **216 slots**, four double chests' worth, in nine rows of
twenty-four over your own inventory. It weighs 28.1 tonnes empty and carries the real car's 71.7 tonnes with every slot
full. It's reached whether its doors are open or shut.

What's in it shows as **wooden crates** on its floor: one as soon as there's anything in a slot, and more as it fills,
stacked three across and three high from each end towards the doors, 144 of them when every slot is full. They're solid:
you walk round them and are stopped by them, and a full car has no room left to stand in. Take items out and crates
go, last in first; if one appears where you're standing you can still walk out of it.

### Coupling

Run a locomotive into other stock and the two couple where they meet: the couplers' knuckles swing shut, the stock
rocks on its springs, and it's part of your train. It goes where the locomotive goes, pulled or pushed, either way
round, and the locomotive's dynamic brake works the whole train's brakes. What the locomotive was doing when it met the stock is
shared with it: run in fast and the train rolls on.

Coupled stock is held by its couplers, not by a length of track: each coupler swings on its pivot to point at the one
it's coupled to, and the two pivots stay the couplers' length apart, round curves as on the straight. On a curve too
tight for the stock (a long car's ends swing out further than its couplers reach) the couplers are drawn out to meet,
and the train goes round all the same.

The **Couple / Uncouple** key (C unless you change it in Controls) works a coupler by hand. In a locomotive's cab it's
the coupler at the end of the locomotive you're looking towards; on foot, the coupler nearest you, within four blocks.
One that's coupled lets go, and the train parts there; one that's free couples to stock standing against it (within
half a block). Stock left without a locomotive stands with its brakes on.

### Throwing switches from the cab

The **Throw Switch Ahead** key (X unless you change it in Controls) throws the next switch ahead of the train you're
driving, as its stand would, to its next route, and for a couple of seconds a line above the hotbar says how far off it is and which way it's
set now. Ahead is the way the train is moving; standing, the way the reverser is set; and in neutral, the way you're
looking. It's the next switch the train's leading wheel will come to as a choice of routes, within 128 blocks along the
track, with any switches before it followed as they're set: not one the train is standing over, and not one it will
run through from one of its branches. The switch needn't have a stand. Left and right are as you see them, looking the
way you are: backing up to a switch with your eyes ahead, the route that leaves to its left is on your right, and is
called the right. A switch stand says it the same way.

### Taking it off

Hit it a few times, as you would a minecart, and it drops as its item. In creative mode one hit removes it. Middle-click
picks its item. It also comes off, as its item, when the track under any of its wheels is broken. Taken out of the
middle of a train, it leaves the stock either side of it as two trains. What's in a tank is lost with it; the items in a
wagon's cargo are dropped where it stood, as a chest's are.

### Walking on it

Stock is solid where its model is. You can walk its decks and platforms, climb its steps by walking at them (the first
step up from the ground too), and stand on its hood and roofs; its hood and its cab's walls stop you, its handrails keep you on
its decks, and you can't build inside it. This works whichever way it stands on the track. The boxcar is walked into
through its doorways, up the steps under them, once a door is slid open.

Ladders are climbed as any ladder is: walk into one and hold forward (or jump) to go up, sneak to hold on. A ladder
holds you to its rungs, following them where they turn in (over the tank's shoulder), so you come off at the top onto
whatever it leads to. The tank car has one up each side to the walkway on top, and the MP15DC has rungs up the side of
its hood.

When it moves it takes you with it, turning you as it turns, a jump included, until you're back on the ground.

### Adding stock

Stock is data: a data pack says what it is, and a resource pack gives its model.

A stock is `data/<namespace>/arcforge_railroading/stock/<name>.json`:

```json
{
  "kind": "locomotive",
  "model": "arcforge_railroading:models/stock/mp15dc.obj",
  "texture": "arcforge_railroading:textures/entity/stock/mp15dc.png",
  "bounds": {"min": [-41.5, -1, -154.8], "max": [41.5, 98.8, 156.8]},
  "body_width": 65,
  "wheel_radius": 10.625,
  "trucks": {
    "front": {
      "group": "truck_front",
      "pivot": -77,
      "axles": [
        {"group": "truck_front.wheelset_front", "z": -105.5},
        {"group": "truck_front.wheelset_rear", "z": -48.5}
      ]
    },
    "rear": {
      "group": "truck_rear",
      "pivot": 77,
      "axles": [
        {"group": "truck_rear.wheelset_front", "z": 48.5},
        {"group": "truck_rear.wheelset_rear", "z": 105.5}
      ]
    }
  },
  "couplers": {
    "front": {
      "group": "coupler_front",
      "pivot": [0, 18.3, -140],
      "face": -153,
      "knuckle": {"groups": ["coupler_front.knuckle", "coupler_front.knuckle_nose"], "pin": [2.8, -151.5]}
    },
    "rear": {
      "group": "coupler_rear",
      "pivot": [0, 18.3, 142],
      "face": 155,
      "knuckle": {"groups": ["coupler_rear.knuckle", "coupler_rear.knuckle_nose"], "pin": [-2.8, 153.5]}
    }
  },
  "mass": 112000,
  "engine": {
    "power": 1119000, "tractive_effort": 276000, "max_speed": 29,
    "diesel": {
      "tank": {"name": "diesel_tank", "box": {"min": [-30, 4, -27], "max": [30, 21, 21]}, "capacity": 4164},
      "fuel": "#arcforge_railroading:locomotive_diesel",
      "idle": 15, "full": 341, "rpm": [315, 900], "start": 3
    },
    "exhausts": [[0, 92.9, -38.5], [0, 92.9, 2.7]]
  },
  "cab": {"seat": [24, 66, 93], "exit": [5, 51, 103], "chair": {"name": "engineer_chair", "group": "chair_engineer", "pivot": [24, 93]},
          "levers": [{"control": "throttle", "name": "throttle", "group": "lever_throttle", "pivot": [8, 87.15], "swing": [38, -38]}]},
  "doors": [
    {"name": "front_cab_door", "group": "door_front", "hinge": [-31.5, 74], "swing": -90},
    {"name": "rear_cab_door", "group": "door_rear", "hinge": [-7.5, 115], "swing": 90}
  ]
}
```

| Key | What it is |
|---|---|
| `kind` | `locomotive` or `rolling_stock` |
| `model`, `texture` | The OBJ model and its texture, as full resource paths |
| `bounds` | The box around the whole model |
| `body_width` | How wide the body is, for the boxes you click and bump into |
| `wheel_radius` | The wheels' radius at the tread |
| `trucks` | The `front` and `rear` trucks: the model `group` that turns, where its `pivot` is along the stock, and its `axles` from the front, each with the `group` that rolls and its place along the stock |
| `couplers` | The `front` and `rear` couplers: the model `group` that swings, the point in the model it swings about (its `pivot`, where its shank leaves the stock), where its pulling `face` is along the stock (from one face to the other is the length of track the stock takes up), and optionally its `knuckle`, the model `groups` that swing shut when it couples and where the `pin` they swing about is, across and along the stock |
| `mass` | Its mass in kg |
| `engine` | A locomotive's engine, and only a locomotive's: its `power` in W, its `tractive_effort` in N (the most it pulls with, from a stand), and its `max_speed` in m/s, which it reaches in notch 8. With `diesel` it's a diesel-electric; without, it runs on nothing |
| `engine.steam` | A steam locomotive. Its water `tank` and its coal `bunker`, each a store as below (the bunker's `capacity` in kg). Optionally `water`, the fluid tag that's water to it (`#minecraft:water`), and how it uses them: `steam_rate`, the mB of water boiled for each kWh (10, a superheated engine; about 14 for a saturated one); `evaporation`, the mB a kg of coal boils (7); and `standby`, the share of its full rate it uses standing in steam (0.03) |
| `engine.electric` | An electric locomotive. Its `battery`, a store as below (its `capacity` in FE), and optionally `auxiliary`, the share of its power its auxiliaries draw whenever it's switched on (0.02) |
| `tank` | A tank for a load, on rolling stock: a store as below, its `capacity` in mB. It takes any liquid, or with `"holds": "gas"` any gas and no liquid |
| `cargo` | Room for items, on rolling stock, opened as a chest: its `name`, the `box` in the model players look at to open it, and its `slots`, 216 at most (up to 54 stand in rows of nine, up to 108 in rows of twelve, up to 162 in rows of eighteen, more in rows of twenty-four). A player standing inside the box opens it by looking at the stock's own solid parts there (a boxcar's floor and walls). Optionally `goods`, what's seen of the load: a model `group` and a `count`, up to 256, for objects under `<group>.0`, `<group>.1` and on, which are drawn, and solid, in that order as the cargo fills (one as soon as there's anything in it, all of them when it's full) Optionally `load`, what it carries in kg with every slot full: it weighs the share of that its slots are full |
| `engine.diesel` | A diesel-electric. The fuel `tank`: its `name`, the `box` in the model players look at to open it (`min` and `max`), and its `capacity` in mB. The `fuel` it burns, a fluid tag. What it burns in mB an hour, `idle` and at `full` power. And its `rpm`, idling and in notch 8: turning over unloaded in a notch it burns `idle` times that notch's rpm over the idle rpm, and its load adds the rest in proportion. And `start`, the seconds its starter cranks it before it runs (3). A steam or an electric locomotive starts at once |
| `engine.exhausts` | Where the engine's exhaust comes out, as points in the model: the tops of its stacks, which smoke while it runs |
| `cab` | A locomotive's cab: the point in the model its driver's `seat` is at (the top of the cushion; the driver's eyes are about a block above it). Optionally the point they're stood at when they get up (`exit`: without it they're put down on the ground beside the locomotive), and the `chair`: its `name`, the model `group` it's made of, and where its post stands, across and along the stock (`pivot`), which it turns on. With a chair, a player drives by using the chair; without one, by using the locomotive anywhere. And `levers`, the handles on the control stand that the model has, one at most for each `control` (`throttle`, `reverser`, `brake`, `horn`, `bell`, and the light switches `front_light`, `rear_light`, `ditch_lights`): its `name`, the model `group` that moves, where its shaft stands, across and along the stock (`pivot`), and how it moves from its first place to its last: its `swing`, how far round the upright through its shaft it's turned in its first place and in its last, in degrees from where the model has it, and its `slide`, how far it has moved by its last place from where the model has it, as `[x, y, z]` in px (a knob that's pushed in). Either can be left out, and a handle with both is swung and then slid. A throttle and a brake have nine places, a reverser three, a light switch three (off, dim, bright), and a horn and a bell two, off and on. A locomotive has its horn and its bell whether or not it has handles for them |
| `fans` | Up to sixteen fans whose rotors spin while a locomotive's engine runs, each with the model `group` that turns and where its shaft stands, across and along the stock (`pivot`): `{"group": "fan_radiator_0", "pivot": [0, -62.5]}`. The rotor turns about the upright through there. It's only drawn: a rotor is nothing to stand on, so leave whatever is round it (its housing, its grille) in the body |
| `lights` | Up to thirty-two lamps, each with the `set` it's switched with (`front`, `rear` or `ditch`), where the middle of its lens is in the model (`at`), which way it faces (`facing`), as `[x, y, z]`, and its lens's `size`, `[width, height]` in px: `{"set": "front", "at": [0, 71.1, -233.46], "facing": [0, 0, -1], "size": [4, 10]}`. Lit, it glows there and lights the world the way it faces |
| `doors` | Up to eight doors players open and shut, each with its `name`, the model `group` that moves, where its `hinge` stands, across and along the stock, and how it moves to stand open: its `swing` about the hinge, in degrees (seen from above with the front at the top, positive is anticlockwise), its `slide`, `[x, y, z]` in px from where the model has it shut (a boxcar's door along its track), or both, swung then slid. A door that only slides is solid where it stands all the way, and its `hinge` is only where a player has to be near to work it: the middle of its doorway. Optionally `time`, how long it takes to open or shut, in seconds: 0.4 unless given |

The model's numbers are in its own units and axes, as Blockbench shows them: px, 16 to a block; x across the track, 0 on
its centre line; y up, 0 at the top of the rail head; z along the track, with the front at the -z end. Wheel treads
stand on y 0, 15 to 19 px either side of the centre line, where the rail heads are. The mass and the engine are in real
units, and for them a block counts as a metre: 29 m/s is 29 blocks a second.

The model is an OBJ with one texture. Its objects are named in dotted groups: everything named under a truck's group
(`truck_front.side_frame_l`) turns with that truck, everything under an axle's group
(`truck_front.wheelset_front.wheel_l`) turns with that wheelset too, everything under a coupler's group swings with
that coupler, everything under a door's group swings with that door, everything under the chair's turns with it,
everything under a control handle's swings with that handle, everything under a fan's spins, and the rest is the
body. Faces must be convex and
wound anticlockwise seen from outside; any normals in the file are ignored. An object that's a closed solid is drawn
from outside only; one that isn't (a pipe without ends, a sheet) is drawn from both sides. The texture's clear texels
are left out, so a sheet painted as a window frame with clear glass in it is a window: that's how the MP15DC's cab is
glazed, a pane across each opening in its walls.

What players stand on and bump into is taken from the model too: the box round each object that fills at least 0.4 of
its box, unless it's under 1.1 px both across and along (a post), or under 1.1 px one way and 4 px the other (a stub).
So a deck, a step's tread, a hood or a straight handrail is solid, and a handrail's post or a bent grab iron isn't. A
straight rail on a slant (beside a stair, or by a door) is solid too, a short length at a time, unless it's a ladder's
stile. An object that's shut all round but isn't a box's shape (it fills under 0.9 of its box: a nose that tapers to a
point, a windshield that leans, a door hung across a corner, a sheet cut to a stair) is solid as it stands: it's cut
into slices 2 px thick along its longer way, each the box round what's in it, so there's room beside the point and
under the lean. A drum a block or more across, round seen along it (a tank), is solid as an eight-sided shape. Three or more
thin bars one above another, 3 to 12 px apart, are a ladder, to climb. A step up to 0.85 of a block (13.6 px) is walked up, and a player
fits where there's 0.4 of a block (6.4 px) across.

The couplers' sounds are `arcforge_railroading:stock.couple` and `stock.uncouple`, made for now of the game's own
sounds; a resource pack can give them recordings. The horn's are `stock.horn_start`, six tenths of a second of it
coming on; `stock.horn`, a loop of its chord, which comes in under the end of that; and `stock.horn_end`, the chord
dying away and its echo, played as the loop is faded out. The bell's is `stock.bell`, a loop of eight strikes. They
aren't recordings either: `tools/horn_bell_sound_gen.py` works them out (a Nathan K5LA's five chimes, D sharp, F
sharp, G sharp, B and D sharp; a bronze bell's partials, struck by an air ringer). How far off each is heard is its
`attenuation_distance` in `sounds.json`. The engine's are `stock.engine_run`, a loop of the engine at 525
rpm that the game plays from 0.6 of its speed at an idle to 1.71 in notch 8, and `stock.engine_crank`, five seconds:
the starter's clack and growl, the cylinders catching, the starter dropping out at two and a half, and the engine
picking up to its idle, which it's at from a little after four; the loop comes in under its last second. They aren't
recordings: `tools/engine_sound_gen.py` works them out (an EMD two-stroke V12's uneven firing, its exhaust, its blower
and its starter, laid out to the times and tones measured off an EMD being started), and a resource pack can replace
them with the real thing. The exhaust is the particle `arcforge_railroading:exhaust`, drawn with the game's own big
smoke.

A store (a tank, a bunker, a battery) is `{"name": ..., "box": {"min": [x, y, z], "max": [x, y, z]}, "capacity": ...}`:
the name it goes by, the box in the model players look at to open it, and how much it holds. A tank for a load can
have a `volume` too, the litres the real one holds, when its `capacity` is more than that: what's in it then weighs as
that share of the real load (left out, a mB weighs as a litre). It can have `"holds": "gas"`, which makes it a
pressure vessel, for gases and not liquids (left out it's `"liquid"`), and a `density`, what a litre of its load
weighs in kg, in place of the fluid's own: a gas has no weight to go by, so a tank for gas without one carries
nothing's weight. Stock has one tank at most: its engine's or one for a load.

A tank for a load can have `ports`, where the liquid terminal's equipment connects to it, up to 8:
`{"kind": ..., "at": [x, y, z], "lid": {"group": ..., "hinge": [x, y, z], "swing": ...}}`. Its `kind` is `top_hatch`
(the loading rack's arm goes into it) or `bottom_outlet` (the unloading line's hose couples to it), and `at` is the
middle of its opening in px. A `lid` is optional: the model group that's its lid, opened by the arm as it comes,
swinging `swing` degrees about a hinge running along the car through `hinge`. The DOT-111's manway is
`{"kind": "top_hatch", "at": [0, 82.6, -13], "lid": {"group": "lid_manway", "hinge": [-8, 82.6, -13], "swing": 100}}`.

What a locomotive of each kind uses, for one whose real figures you don't have:

| Kind | Uses | For a 1,000 kW engine at full power |
|---|---|---|
| Diesel-electric | Fuel: `idle` and `full` in mB an hour. About 0.3 mB an hour for each kW at `full` (the MP15DC's 341 for 1,119 kW), and 4 to 5% of that at `idle` | 300 mB an hour |
| Steam | Water: `steam_rate` mB a kWh. Coal: that over `evaporation`. Standing in steam, `standby` of both. Left out they're 10, 7 and 0.03 | 10,000 mB of water and 1,430 kg of coal an hour; 300 mB and 43 kg standing |
| Electric | FE: the config's `fePerKwh` (128) for each kWh its motors draw, and `auxiliary` (0.02) of its power on top while it's switched on | 130,560 FE an hour, 1.8 FE a tick |

Size a steam locomotive's tank and bunker from those: a real tender holds four to eight hours' water and coal at
full power (so 40,000 to 80,000 mB and 6,000 to 11,000 kg for 1,000 kW), a tank engine one to two. At 128 FE a kWh an
electric locomotive costs the same Diesel through an Arcforge Diesel Generator as a diesel-electric burns for the same
work. All of it is real time, and `fuelUse` multiplies all of it.

What counts as coal, and how much each piece is, is the data map `arcforge_railroading:locomotive_fuels`
(`data/<namespace>/data_maps/item/locomotive_fuels.json`), keyed by item or item tag: `{"kg": 100}`.

The stock's name is `stock.<namespace>.<name>` in the language file, and each door's, the chair's, each store's and
each control handle's is `stock.<namespace>.<name>.<their name>`. A handle going into its place sounds
`arcforge_railroading:stock.lever`. The fluid tag `arcforge_railroading:locomotive_diesel` is what the MP15DC
burns: Arcforge's Diesel, and whatever a data pack adds to it. A door's sounds are `arcforge_railroading:stock.door_open` and
`stock.door_close`. Its item's icon is a case for it in
`assets/arcforge_railroading/items/stock.json`; without one it shows the MP15DC's. `java tools/StockIconGen.java <name>`
draws an icon from one of the mod's own models.

The MP15DC's Blockbench model is `blockbench/mp15dc.bbmodel`, with its coupler on its own, for other stock, in
`blockbench/coupler.bbmodel`; `tools/mp15dc_model_gen.py` wrote both, and the OBJ and texture the mod loads. The tank
car's is `blockbench/DOT-111 Tank Car (23,000 gal).bbmodel`, from `tools/dot-111_tank_car_23000_gal_model_gen.py`. In
the game's own files it's `dot-111_tank_car_23000_gal`, as near its name as a resource can be called. The pressure
car's is `blockbench/DOT-112 Tank Car (33,700 gal).bbmodel`, from `tools/dot-112_tank_car_33700_gal_model_gen.py`,
which was measured off a model of an ACF 33,100 gallon LPG tank car, none of whose mesh is in it; its length and truck
centres are the published ones for a 33,700 gallon DOT-112J340W. The covered hopper's is
`blockbench/Covered Hopper (3-Bay).bbmodel`, from `tools/covered_hopper_3bay_model_gen.py`, which was measured off a
model of a Santa Fe ACF Center Flow three-bay covered hopper, none of whose mesh is in it; its length is the published
one for a 4,600 cubic foot car. The boxcar's is `blockbench/Boxcar (50 ft).bbmodel`, from
`tools/boxcar_50ft_model_gen.py`, which was measured off a model of an FMC 5,347 cubic foot boxcar, none of whose mesh
is in it; its length is the published one. Its doors as groups of their own, its doorways, its floor and lining and the
steps under its doorways were added for the game, so it can be walked into, and so were its crates. The GP38-2's is
`blockbench/gp38-2.bbmodel`, from `tools/gp38-2_model_gen.py`; the railroad's name and emblem on it were painted by
hand, and the generator lays them on again from `tools/gp38-2_lettering.png`. The SD9043MAC's is
`blockbench/sd9043mac.bbmodel`, from `tools/sd9043mac_model_gen.py`. The SD60M's is `blockbench/sd60m.bbmodel`, from
`tools/sd60m_model_gen.py`; what the published figures don't give was measured off "BNSF EMD SD60M Triclops" by
OUTPISTON ([Sketchfab](https://sketchfab.com/3d-models/bnsf-emd-sd60m-triclops-b47a7e23b433477598f5b06841b2e945),
CC-BY-NC-SA-4.0), none of whose mesh is in it. The railroad's name and emblem aren't painted on it: a blank box
outlined in black stands where each goes.

## The liquid terminal

A liquid terminal fills tank cars from above and empties them from below, a car at a time at each of its **spots**.

**Putting it up.** Use a **Liquid Loading Rack** or a **Liquid Unloading Station** on straight track where the middle
of a car is to stand, from the side of the track it's to go on. It puts up a whole spot: the loading rack is a raised
platform with stairs up at its front, an end cap at its rear, and a swinging arm over the track; the unloading station
is a low line beside the rails with a hose that reaches under the car. Either kind can stand alone, and both can share a
spot: use the other item inside a spot that has one and it's added to it, and the spot both fills and empties. A rack is
put up next to the end of one there already (within a spot's length) joins on as its next spot; its ends open and
close to suit, the stairs and end caps going to the ends of the whole run. A spot is 21 or 22 blocks long, so that a
string of them stands one to each car of a train of DOT-111s coupled end to end. Nothing but air, grass or snow can be
in the way of its blocks, or it isn't put up and you're told where. Break any block of a rack or a line with a pickaxe
and that one comes down whole, and you get the item back.

**Headers.** Each spot's rack and line have a header, a pipe running their length, each holding **32,000 mB**. Pipes
connect to either header at any of its blocks (the rack's runs along its top, the line's on the ground), and what's in
neighbouring spots' headers evens out between them. The rack also fills itself from anything beside its header that
holds fluid, and the line empties itself into anything beside its header that takes it. Use a header block to see
what's in it.

**The controller.** A **Terminal Controller**, set down within 24 blocks of a spot, works every spot of the run
that spot is part of. Use it to set it up:

| Button | What it does |
|---|---|
| Mode | **Manual**: nothing happens until you press **Start**. Each spot with a car at it then fills or empties it, and when every spot is done the run is **Done**. **Stop** puts everything away at once. **Automatic**: any car that stands at a spot is filled or emptied, with no need to start it |
| Job | **Load** (through the rack's arm) or **Unload** (through the line's hose) |
| Redstone | **Ignored**, **Works while powered** or **Works while unpowered**. Held off, the equipment is put away, and a manual run waits to start again |

Its lamp is teal while it's idle, amber while a spot is busy, and green when a manual run is done; the screen says the
same, and how many spots and cars it's working and how far along they are. A comparator reads how full the cars are
when loading (how empty when unloading), and 15 once a manual run is done.

**At a spot.** A car has to stand still, with a port where the equipment reaches it: a top hatch for the rack's arm, a
bottom outlet for the line's hose (the DOT-111 has both). Loading, the arm swings out over the car, its lid opens, and
the arm is let down into the hatch; unloading, the hose swings out under the car and couples to its outlet. Fluid moves
at **1,000 mB a tick** until the car is full or empty; if the header runs dry (or, unloading, fills up) the equipment
waits where it is for more. Then the equipment goes back the way it came and the lid shuts. If the car moves, or the controller stops, the equipment is put
away there and then. A car that already holds something different isn't touched.

**The spot marker.** A **Spot Marker** beside the track shows the nearest spot within 24 blocks: **red** while its arm
or hose is out, so the train isn't to move, and **green** when both are put away.

## Config

`config/arcforge_railroading-common.toml`. Changes apply straight away. Section `track`:

| Key | Default | What it does |
|---|---|---|
| `minRadius` | 6.0 | The tightest curve allowed: its radius in blocks, to the track's centre line, where the curve turns tightest. At least 2 |
| `maxLength` | 64 | The longest piece one placement builds, and how far from the start you can aim |
| `maxGrade` | 0.25 | The steepest climb allowed, rise over run (0.25 is 1 in 4) |
| `maxRise` | 8 | The most one curve may climb or fall, in blocks |
| `blocksPerTrack` | 1.0 | Blocks of curve each Track item pays for |

The server checks every build against its own config. If a player's config differs from the server's, their ghost can
disagree with what the server allows.

Section `stock`:

| Key | Default | What it does |
|---|---|---|
| `fuelUse` | 1.0 | How fast locomotives use what they run on (fuel, water, coal, FE), as a multiple of what the real engine uses. 72 is a day's worth in a Minecraft day; at 0 they need it to run but never use any up |
| `fePerKwh` | 128.0 | The FE an electric locomotive draws for each kWh |

Section `view`, which is each player's own:

| Key | Default | What it does |
|---|---|---|
| `viewDistance` | 512 | How far off curves, turnouts and stock are drawn, in blocks: further than other entities and block entities are, so a yard doesn't lose its switches and its trains before its straight track. Never further than the game's render distance, nor stock further than the server's view distance. Lower it if a big yard far off slows the game |

## For mod developers

`TrackPaths.routes(level, pos, dir)` returns every path that leaves a track block's end in a direction: each curve on
that end, in the order they were built, then the straight run of track blocks if there is one. `TrackPaths.at` returns
just one: the first curve, or the straight run. Each `TrackPath` gives its `length()`, and its `positionAt(s)` and
`tangentAt(s)` at any distance `s` along it.

A junction on a curve is a joint: a `TrackJointBlock` in the block its point lies in, with nothing to see or touch but
its curves. It's a node as a track block is, with the same block entity holding the curves that end there, but it has
no straight track, and its curves end at the point itself (`TrackBlockEntity.anchor()`), not at the block's edge. A
`TrackConnection` says which of its ends are at joints (`aJoint()`, `bJoint()`, `jointAt(pos)`) and where it ends
(`end(pos)`). `TrackJoints.CurvePoint` names a point on a curve; `TrackPlacement.plan` takes one as either end
(`TrackPlacement.End.on(point)`), and its `Build` lists the curves it cuts (`joints()`).

`TrackGraph.get(serverLevel)` is the dimension's track graph, saved with it, so routes can be found without the track's
chunks loaded. Its vertices are the track blocks where curves leave, lines cross or a line ends, and the joints; its
edges are the straight runs between them and the curves. `routes(pos, dir)` lists the ways on from a node end (or from anywhere along a
straight edge), each with the vertex it reaches; `route(pos, dir)` is the one its switch is set to (`setSwitch`), the
first until it's set; `network(pos)` is every vertex joined to it. The graph follows every change to the track, and track
from before it joins as its chunk loads.

A `TrackPosition` is a place on the track, as a wheel has one: a track block, a direction along it, the curve it's on if
it's on one, and how far along. `graph.positionAt(pos, dir)` is the position at a block, `graph.locate(position)` the
track a position is on (null once that track is gone), and `TrackStretch.around(graph, position, behind, ahead)` the
track either side of it as one line, through every vertex by the route a train would take, with `positionAt(d)`,
`tangentAt(d)` and `at(d)` at any distance `d` along it; `TrackStretch.through` does the same by way of the places a
train's other wheels are. `StockPose.solve(stretch, definition)` stands a stock on a stretch, and `StockPlacement.plan`
and `place` put one in the world.

`Trains.get(serverLevel)` is the dimension's trains, saved with it. A `Train` is its `vehicles()`, from the front, and
its `speed()`; a `Vehicle` is one locomotive or wagon: its `stock()`, its `pose()` on the track, which way round it is
in its train, and its controls. `trains.couple` joins two trains by an end of each, `trains.uncouple` parts one, and
`trains.work(level, vehicle, front)` does whichever a vehicle's coupler can, as the key does. The trains tick
themselves at the end of each level tick. The stock entities are only how vehicles are shown while their chunks are
loaded (`vehicle.entity()`, `entity.vehicle()`), and aren't saved.

## Building

The mod compiles against Arcforge's API, which is kept in `libs/maven`. Arcforge is required, so to run the game or the
game tests, point `arcforge_jar` at an Arcforge 2.7.0 or later jar:

```
./gradlew build
./gradlew runClient -Parcforge_jar=path/to/arcforge-2.7.0+26.3.jar
./gradlew runGameTestServer -Parcforge_jar=path/to/arcforge-2.7.0+26.3.jar
```

`arcforge_jar` can also go in `~/.gradle/gradle.properties`.

## License

MIT. See [LICENSE](LICENSE).
