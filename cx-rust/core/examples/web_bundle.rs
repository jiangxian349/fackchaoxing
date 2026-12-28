//! Print the Android expressions without starting Android or running a network service.
#[path = "../src/web.rs"]
mod web;

fn main() {
    print!("{}\0{}", web::BODY, web::PROBE);
}
