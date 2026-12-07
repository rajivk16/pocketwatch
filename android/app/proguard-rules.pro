# nothing is reflected or serialised; the defaults are enough

# The ground is named by class in res/drawable/ground.xml and built by reflection.
-keep class io.github.rajivk16.pocketwatch.theme.GroundDrawable { public <init>(); }
