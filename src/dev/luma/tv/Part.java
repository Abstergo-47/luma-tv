package dev.luma.tv;

/** A piece of the launcher that works on MainActivity's views and state. The activity is set before the subclass's own
 *  fields are initialised, so they can use it. */
abstract class Part {
    final MainActivity activity;
    Part(MainActivity activity){this.activity=activity;}
}
