//! The only WebView assembly point. All dependencies are compiled into the library.
//! No JavaScript is loaded from files or the network on the phone.
pub const PROBE: &str = concat!(
    "(",
    include_str!("../web/peek.js"),
    ")((",
    include_str!("../web/dom.js"),
    ")())"
);
pub const BODY: &str = concat!(
    "(function(cmd){'use strict';const dom=(",
    include_str!("../web/dom.js"),
    ")();const geometry=(",
    include_str!("../web/geometry.js"),
    ")(dom);const blanks=(",
    include_str!("../web/blanks.js"),
    ")(dom,geometry);const choices=(",
    include_str!("../web/choices.js"),
    ")(dom,geometry);const guard=(",
    include_str!("../web/binding.js"),
    ")(dom,geometry,blanks,choices);return (",
    include_str!("../web/page.js"),
    ")(guard,cmd,",
    include_str!("../web/mobile.js"),
    ",dom,",
    include_str!("../web/reader.js"),
    ");})"
);
